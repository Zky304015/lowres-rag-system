package com.lowres.rag.api.dto;

/**
 * 评测进度：stage、percent、done、total
 *
 * @param stage   running / metrics / export / done / failed
 * @param percent 0—100
 * @param done    已完成题次
 * @param total   总题次（题数 × 系统数）
 */
public record EvalProgress(String stage, int percent, int done, int total) {

    public static EvalProgress idle() {
        return new EvalProgress("idle", 0, 0, 0);
    }
}