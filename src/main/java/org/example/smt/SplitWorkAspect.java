package org.example.smt;

import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.Signature;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.annotation.Pointcut;
import org.aspectj.lang.reflect.MethodSignature;
import org.springframework.stereotype.Component;

import javax.annotation.PostConstruct;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;

/**
 * 拆分work
 **/
@Aspect
@Component
@Slf4j
public class SplitWorkAspect {

    // 添加初始化日志
    @PostConstruct
    public void init() {
        log.info("===== SplitWorkAspect 初始化完成 =====");
    }

    /**
     * 切入点表达式，拦截方法上有@NeedSplitParaAnnotation注解的所有方法
     *
     * @return void
     */
    @Pointcut("@annotation( org.example.smt.SplitWorkAnnotation)")
    public void needSplit() {
        log.info("===== 定义切点 needSplit =====");
    }


    /**
     * @param pjp
     * @return {@link Object}
     * @throws Throwable
     */
    @Around("needSplit()")
    public Object around(ProceedingJoinPoint pjp) throws Throwable {
        Signature signature = pjp.getSignature();
        MethodSignature methodSignature = (MethodSignature) signature;
        Method targetMethod = methodSignature.getMethod();
        SplitWorkAnnotation splitWorkAnnotation = targetMethod.getAnnotation(SplitWorkAnnotation.class);
        Object[] args = pjp.getArgs();

        int splitLimit = splitWorkAnnotation.splitLimit();
        int splitGroupNum = splitWorkAnnotation.splitGroupNum();
        int shardsNum= splitWorkAnnotation.shardsNum();

        if (args == null || args.length == 0 || splitLimit <= splitGroupNum) {
            return pjp.proceed();
        }

        int needSplitParamIndex = -1;
        for (int i = 0; i < targetMethod.getParameters().length; i++) {
            Parameter parameter = targetMethod.getParameters()[i];
            NeedSplitParam needSplitParam = parameter.getAnnotation(NeedSplitParam.class);
            if (needSplitParam != null) {
                needSplitParamIndex = i;
                break;
            }
        }

        if (needSplitParamIndex == -1) {
            return pjp.proceed();
        }
        Object needSplitParam = args[needSplitParamIndex];


        //只能处理Object[] 和 Collection
        if (!(needSplitParam instanceof Object[]) && !(needSplitParam instanceof List) && !(needSplitParam instanceof Set)) {
            return pjp.proceed();
        }

        boolean notMeetSplitLen = (needSplitParam instanceof Object[] && ((Object[]) needSplitParam).length <= splitLimit)
                || (needSplitParam instanceof List && ((List) needSplitParam).size() <= splitLimit)
                || (needSplitParam instanceof Set && ((Set) needSplitParam).size() <= splitLimit);
        if (notMeetSplitLen) {
            return pjp.proceed();
        }


        // 去重
        if (needSplitParam instanceof List) {
            List<?> list = (List<?>) needSplitParam;
            if (list.size() > 1) {
                needSplitParam = new ArrayList<>(new HashSet<>(list));
            }
        }

        List<Set<Object>> batchList = getBatchNum(needSplitParam, splitGroupNum,shardsNum);
        if (batchList.isEmpty()) {
            return pjp.proceed();
        }
        if (batchList.size() == 1) {
            return pjp.proceed();
        }
        long start = System.currentTimeMillis();
        CompletableFuture<?>[] futures = new CompletableFuture[batchList.size()];
        ThreadPoolEnum threadPool = splitWorkAnnotation.setThreadPool();
        if (threadPool == null) {
            return pjp.proceed();
        }

        try {
            for (int currentBatch = 0; currentBatch < batchList.size(); currentBatch++) {
                int finalNeedSplitParamIndex = needSplitParamIndex;
                Object finalNeedSplitParam = needSplitParam;
                int finalCurrentBatch = currentBatch;
                futures[currentBatch] = CompletableFuture.supplyAsync(() -> {
                    Object[] dest = new Object[args.length];
                    System.arraycopy(args, 0, dest, 0, args.length);
                    try {
                        Set<Object> batch = batchList.get(finalCurrentBatch);
                        dest[finalNeedSplitParamIndex] = convertBatchDataToTargetType(batch,finalNeedSplitParam);
                        //System.out.println("\n\n\n\n\n######"+JsonUtils.toJson(args[finalNeedSplitParamIndex]));
                        //System.out.println("######"+JsonUtils.toJson(dest[finalNeedSplitParamIndex])+"\n\n\n\n\n");
                        return pjp.proceed(dest);
                    } catch (Throwable e) {
                        throw new RuntimeException(e);
                    }
                }, threadPool.getThreadPoolExecutor());
            }
            CompletableFuture<Void> all = CompletableFuture.allOf(futures);
            all.get();
            Class<? extends HandleReturn> handleReturn = splitWorkAnnotation.handlerReturnClass();

            List<Object> resultList = new ArrayList<>(futures.length);
            for (CompletableFuture<?> future : futures) {
                resultList.add(future.get());
            }
            long end = System.currentTimeMillis();
            log.info("{} #: {}ms", targetMethod.getName(), end - start);
            return handleReturn.getDeclaredMethods()[0].invoke(handleReturn.getDeclaredConstructor().newInstance(), resultList);
        } catch (InterruptedException | ExecutionException e) {
            throw new RuntimeException(e);
        }
    }

    /**
     * 哈希分片，确保每个分片大小不超过 splitGroupNum
     * @param needSplitParam1 待分片的数据（数组或集合）
     * @param splitGroupNum 每个分片组最大大小
     * @param shardsNum 哈希分片数量
     * @return 分片后的数据集合列表（每个 Set 的大小 <= splitGroupNum）
     */
    public List<Set<Object>> getBatchNum(Object needSplitParam1, Integer splitGroupNum, Integer shardsNum) {
        if (shardsNum == null || shardsNum <= 0) {
            throw new IllegalArgumentException("shardsNum must be greater than 0");
        }
        if (splitGroupNum == null || splitGroupNum <= 0) {
            throw new IllegalArgumentException("splitGroupNum must be greater than 0");
        }

        // 1. 先进行哈希分片
        List<Set<Object>> hashShards = new ArrayList<>(shardsNum);
        for (int i = 0; i < shardsNum; i++) {
            hashShards.add(new HashSet<>());
        }

        // 将数据分配到哈希分片
        int totalSize = 0;
        if (needSplitParam1 instanceof Object[]) {
            Object[] splitParam = (Object[]) needSplitParam1;
            totalSize = splitParam.length;
            for (Object item : splitParam) {
                int shardIndex = Math.abs(item.hashCode() % shardsNum);
                hashShards.get(shardIndex).add(item);
            }
        } else if (needSplitParam1 instanceof Collection) {
            Collection<?> splitParam = (Collection<?>) needSplitParam1;
            totalSize = splitParam.size();
            for (Object item : splitParam) {
                int shardIndex = Math.abs(item.hashCode() % shardsNum);
                hashShards.get(shardIndex).add(item);
            }
        } else {
            // 单个元素
            hashShards.get(0).add(needSplitParam1);
            return hashShards;
        }

        // 2. 检查每个哈希分片的大小，如果超过 splitGroupNum，则继续拆分
        List<Set<Object>> finalResult = new ArrayList<>();

        for (Set<Object> shard : hashShards) {
            if (shard.size() <= splitGroupNum) {
                // 大小符合要求，直接添加
                finalResult.add(shard);
            } else {
                // 大小超过限制，需要拆分成多个组
                List<Set<Object>> subGroups = splitLargeShard(shard, splitGroupNum);
                finalResult.addAll(subGroups);
            }
        }

        return finalResult;
    }

    /**
     * 拆分过大的分片（保持原分片内的数据完整性，按大小平均拆分）
     * @param largeShard 过大的分片
     * @param maxSize 每组最大大小
     * @return 拆分后的分组列表
     */
    private List<Set<Object>> splitLargeShard(Set<Object> largeShard, int maxSize) {
        List<Set<Object>> groups = new ArrayList<>();
        List<Object> items = new ArrayList<>(largeShard);

        // 计算需要拆分成多少组
        int groupCount = (items.size() + maxSize - 1) / maxSize;
        int avgSize = items.size() / groupCount;
        int remainder = items.size() % groupCount;

        int start = 0;
        for (int i = 0; i < groupCount; i++) {
            int currentSize = avgSize + (i < remainder ? 1 : 0);
            int end = start + currentSize;

            Set<Object> group = new HashSet<>(items.subList(start, end));
            groups.add(group);

            start = end;
        }

        return groups;
    }

    /**
     * 将 Set<Object> 转换为目标参数类型
     *
     * @param batchData 批次数据（Set<Object>）
     * @param targetParam 原始参数（用于获取类型信息）
     * @return 转换后的参数对象
     */
    public Object convertBatchDataToTargetType(Set<Object> batchData, Object targetParam) {
        if (targetParam == null) {
            return batchData;
        }

        // 转换为数组
        if (targetParam instanceof Object[]) {
            // 获取数组组件类型
            Class<?> componentType = targetParam.getClass().getComponentType();
            Object[] array = (Object[]) java.lang.reflect.Array.newInstance(componentType, batchData.size());
            int i = 0;
            for (Object item : batchData) {
                array[i++] = convertItemToType(item, componentType);
            }
            return array;
        }
        // 转换为 List
        else if (targetParam instanceof List) {
            return new ArrayList<>(batchData);
        }
        // 转换为 Set（原样返回即可）
        else if (targetParam instanceof Set) {
            Set<Object> resultSet;
            try {
                // 尝试创建相同类型的Set实例
                resultSet = (Set<Object>) targetParam.getClass().getDeclaredConstructor().newInstance();
                resultSet.addAll(batchData);
                return resultSet;
            } catch (Exception e) {
                // 降级使用 HashSet
                return new HashSet<>(batchData);
            }
        }
        // 其他类型（如 String, Integer 等基本类型）
        else {
            // 如果批次只有一个元素，返回该元素
            if (batchData.size() == 1) {
                return convertItemToType(batchData.iterator().next(), targetParam.getClass());
            }
            // 否则返回整个Set
            return batchData;
        }
    }

    /**
     * 将单个元素转换为目标类型
     */
    private Object convertItemToType(Object item, Class<?> targetType) {
        if (item == null) {
            return null;
        }

        if (targetType.isInstance(item)) {
            return item;
        }

        // 类型转换
        if (targetType == Integer.class || targetType == int.class) {
            return Integer.valueOf(item.toString());
        } else if (targetType == Long.class || targetType == long.class) {
            return Long.valueOf(item.toString());
        } else if (targetType == String.class) {
            return item.toString();
        } else if (targetType == Boolean.class || targetType == boolean.class) {
            return Boolean.valueOf(item.toString());
        } else if (targetType == Double.class || targetType == double.class) {
            return Double.valueOf(item.toString());
        }

        return item;
    }

    public static void main(String[] args) {
        Integer[] int1 = new Integer[]{1};
        System.out.println(int1 instanceof Object[]);

        List<Integer> list = new ArrayList<>();
        Set<Integer> set = new HashSet<>();
        System.out.println(list instanceof Collection);
        System.out.println(set instanceof Collection);
        System.out.println(null instanceof Collection);

        Object obj = 1;
        System.out.println(obj.getClass());
    }
}