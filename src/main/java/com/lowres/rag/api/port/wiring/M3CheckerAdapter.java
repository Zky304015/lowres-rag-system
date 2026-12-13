package com.lowres.rag.api.port.wiring;

import com.lowres.rag.api.dto.ClaimItem;
import com.lowres.rag.api.dto.ClaimLabel;
import com.lowres.rag.api.dto.ClaimSpan;
import com.lowres.rag.api.dto.EvidenceItem;
import com.lowres.rag.api.port.CheckerPort;
import com.lowres.rag.service.check.Claim;
import com.lowres.rag.service.check.CheckReport;
import com.lowres.rag.service.check.CheckService;
import com.lowres.rag.service.check.VerifyLabel;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * M3 校验口：把 {@link CheckService} 的断言结果翻译成网关的 {@link ClaimItem}。
 *
 * <p>枚举必须显式映射，不能依赖 {@code name()}：M3 的 {@link VerifyLabel} 是三值
 * （support / contradict / unsupported），网关的 {@link ClaimLabel} 是四值，
 * 多出的 {@code pending} 专门表示"还没校验"，对应 M3 里 label 仍为 null 的断言。</p>
 */
@Component
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(prefix = "app.integration", name = "enabled", havingValue = "true", matchIfMissing = true)
public class M3CheckerAdapter implements CheckerPort {

    private final CheckService checkService;

    public M3CheckerAdapter(CheckService checkService) {
        this.checkService = checkService;
    }

    @Override
    public List<ClaimItem> check(String answer, List<EvidenceItem> evidence) {
        CheckReport report = checkService.check(answer, M3GeneratorAdapter.toEvidence(evidence));
        List<Claim> claims = report.claims();
        if (claims.isEmpty()) {
            return List.of();
        }
        List<ClaimItem> items = new ArrayList<>(claims.size());
        int index = 1;
        for (Claim claim : claims) {
            items.add(new ClaimItem(
                    "c" + index++,
                    claim.text(),
                    toLabel(claim.label()),
                    toSpan(claim),
                    claim.score(),
                    claim.label() == null ? null : claim.label().code()));
        }
        return items;
    }

    static ClaimLabel toLabel(VerifyLabel label) {
        if (label == null) {
            return ClaimLabel.PENDING;
        }
        return switch (label) {
            case SUPPORT -> ClaimLabel.SUPPORT;
            case CONTRADICT -> ClaimLabel.CONTRADICT;
            case UNSUPPORTED -> ClaimLabel.UNSUPPORTED;
        };
    }

    private static ClaimSpan toSpan(Claim claim) {
        String segId = claim.bestSegId();
        if (segId == null || segId.isBlank()) {
            return ClaimSpan.none();
        }
        int start = Math.max(0, claim.start());
        int end = Math.max(start, claim.end());
        return new ClaimSpan(segId, start, end);
    }
}
