package org.example.smt;

import java.util.List;

/**
 * 处理返回结果接口
 *
 * @date: 2021年08月13日15:42
 **/
public interface HandleReturn {

    /**
     * 处理返回结果方法
     *
     * @param t 拆分后多次请求结果
     * @return R 处理后的返回结果
     */
    Object handleReturn(List t);
}
