 这是一个多线程查询示例demo，基于aspect 实现，使用非常方便。
 
例如代码示例，表示基于 userIds 参数拆分成多个线程查询来提高查询性能
参数说明：
splitLimit：表示超过多少开始拆分
splitGroupNum：表示拆分后每组多少
shardsNum：哈希分片数，用于分表

```java
 @SplitWorkAnnotation(setThreadPool = ThreadPoolEnum.LIST_VALUE_LE_TIME_EXECUTOR_SERVICE, splitLimit = 3, splitGroupNum = 2, shardsNum = 3)
 public List<MyUser> GetUserByIds(@NeedSplitParam List<Integer> userIds)
```

