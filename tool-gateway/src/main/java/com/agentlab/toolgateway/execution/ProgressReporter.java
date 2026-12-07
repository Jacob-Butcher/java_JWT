package com.agentlab.toolgateway.execution;

/** 工具执行进度回调；没有 progressToken 时使用 NOOP。 */
@FunctionalInterface
public interface ProgressReporter {

    void report(double progress, String message);

    ProgressReporter NOOP = (progress, message) -> {};
}
