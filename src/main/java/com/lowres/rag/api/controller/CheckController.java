package com.lowres.rag.api.controller;

import com.lowres.rag.api.dto.ApiResponse;
import com.lowres.rag.api.dto.CheckRequest;
import com.lowres.rag.api.dto.CheckResponse;
import com.lowres.rag.api.dto.ClaimItem;
import com.lowres.rag.api.dto.ClaimLabel;
import com.lowres.rag.api.error.BizException;
import com.lowres.rag.api.error.ErrorCode;
import com.lowres.rag.api.port.CheckerPort;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * POST /api/check：断言校验（独立入口，便于单独调参与答辩演示）。
 * 主链路里由 AskController 直接调用 CheckerPort，本接口用于单独验证校验分支。
 */
@RestController
@RequestMapping("/api")
public class CheckController {

    private final CheckerPort checker;

    public CheckController(CheckerPort checker) {
        this.checker = checker;
    }

    @PostMapping("/check")
    public ApiResponse<CheckResponse> check(@Valid @RequestBody CheckRequest request) {
        List<ClaimItem> claims;
        try {
            claims = checker.check(request.answer(), request.evidence());
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw new BizException(ErrorCode.CHECK_FAILED, "断言校验失败：" + e.getMessage(), e);
        }
        long support = claims.stream().filter(c -> c.label() == ClaimLabel.SUPPORT).count();
        double ratio = claims.isEmpty() ? 0.0 : Math.round(support * 10000.0 / claims.size()) / 10000.0;
        return ApiResponse.ok(new CheckResponse(claims, ratio));
    }
}