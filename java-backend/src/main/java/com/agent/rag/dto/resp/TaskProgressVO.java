package com.agent.rag.dto.resp;

/** 知识库管理者共享的任务进度，不包含任务错误详情。 */
public record TaskProgressVO(String taskId, String status, String stage, Integer completed, Integer total) {
    public boolean active() {
        return "PENDING".equals(status) || "PROCESSING".equals(status);
    }
}
