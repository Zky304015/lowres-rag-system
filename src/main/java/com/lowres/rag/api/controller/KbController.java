package com.lowres.rag.api.controller;

import com.lowres.rag.api.dto.KbImportResponse;
import com.lowres.rag.api.dto.KbReindexResponse;
import com.lowres.rag.api.dto.ApiResponse;
import com.lowres.rag.api.error.BizException;
import com.lowres.rag.api.error.ErrorCode;
import com.lowres.rag.api.port.KbPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * POST /api/kb/import、POST /api/kb/reindex：知识库导入与重建。
 * <p>
 * 导入支持两种形态：带 multipart 文件，或不带文件（读取 app.paths.raw 下的既有语料）。
 * 真实清洗、去重、切分由成员1 的 IngestTool 完成，本接口只做转交与结果包装。
 */
@RestController
@RequestMapping("/api")
public class KbController {

    private static final Logger log = LoggerFactory.getLogger(KbController.class);

    private final KbPort kb;

    public KbController(KbPort kb) {
        this.kb = kb;
    }

    @PostMapping("/kb/import")
    public ApiResponse<KbImportResponse> importCorpus(
            @RequestParam(value = "lang", required = false, defaultValue = "sw") String lang,
            @RequestParam(value = "file", required = false) MultipartFile file) {
        String filename = file == null ? "" : file.getOriginalFilename();
        long bytes = file == null ? 0L : file.getSize();
        try {
            KbPort.ImportOutcome outcome = kb.importCorpus(lang, filename, bytes);
            return ApiResponse.ok(new KbImportResponse(
                    outcome.added(), outcome.skipped(), outcome.warnings()));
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