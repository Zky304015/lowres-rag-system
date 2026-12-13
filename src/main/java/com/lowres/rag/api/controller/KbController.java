package com.lowres.rag.api.controller;

import com.lowres.rag.api.dto.ApiResponse;
import com.lowres.rag.api.dto.KbImportResponse;
import com.lowres.rag.api.dto.KbReindexResponse;
import com.lowres.rag.api.dto.KbWarning;
import com.lowres.rag.api.error.BizException;
import com.lowres.rag.api.error.ErrorCode;
import com.lowres.rag.api.port.KbPort;
import com.lowres.rag.service.gateway.KbIndexTracker;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

/**
 * POST /api/kb/import、POST /api/kb/reindex：知识库导入与重建。
 * <p>
 * 导入支持两种形态：带 multipart 文件，或不带文件（读取 app.paths.raw 下的既有语料）。
 * 真实清洗、去重、切分由成员1 的 IngestTool 完成，本接口只做转交与结果包装。
 * <p>
 * 告警格式双兼容：成员1 给结构化 {@code [{line,message}]} 就直接透传；
 * 只给"第 12 行：text 字段缺失"这种文本，就在这里解析出行号，前端表格照常能用。
 */
@RestController
@RequestMapping("/api")
public class KbController {

    private static final Logger log = LoggerFactory.getLogger(KbController.class);

    private final KbPort kb;
    private final KbIndexTracker tracker;

    public KbController(KbPort kb, KbIndexTracker tracker) {
        this.kb = kb;
        this.tracker = tracker;
    }

    @PostMapping("/kb/import")
    public ApiResponse<KbImportResponse> importCorpus(
            @RequestParam(value = "lang", required = false, defaultValue = "sw") String lang,
            @RequestParam(value = "file", required = false) MultipartFile file) {
        String filename = file == null ? "" : file.getOriginalFilename();
        long bytes = file == null ? 0L : file.getSize();
        try {
            // 把字节一起传下去：只传长度的话实现方无法落盘，导入会变成空操作
            byte[] content = file == null ? null : file.getBytes();
            KbPort.ImportOutcome outcome = kb.importCorpus(lang, filename, content);
            List<KbWarning> warnings = outcome.resolvedWarnings();
            tracker.recordImport(outcome.added(), outcome.skipped());
            return ApiResponse.ok(KbImportResponse.ofStructured(
                    outcome.added(), outcome.skipped(), warnings, filename));
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            log.error("语料导入失败", e);
            throw new BizException(ErrorCode.KB_IMPORT_FAILED, "语料导入失败：" + e.getMessage(), e);
        }
    }

    @PostMapping("/kb/reindex")
    public ApiResponse<KbReindexResponse> reindex() {
        try {
            KbPort.ReindexOutcome outcome = kb.reindex();
            tracker.recordReindex(outcome.segments(), outcome.elapsedMs());
            return ApiResponse.ok(new KbReindexResponse(
                    outcome.status(), outcome.segments(), outcome.elapsedMs()));
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            log.error("重建索引失败", e);
            throw new BizException(ErrorCode.RETRIEVE_FAILED, "重建索引失败：" + e.getMessage(), e);
        }
    }
}