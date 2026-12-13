package com.lowres.rag.support;

import com.lowres.rag.api.dto.CandidateItem;
import com.lowres.rag.api.dto.ClaimItem;
import com.lowres.rag.api.dto.ClaimLabel;
import com.lowres.rag.api.dto.ClaimSpan;
import com.lowres.rag.api.dto.EvidenceItem;
import com.lowres.rag.api.port.CheckerPort;
import com.lowres.rag.api.port.GeneratorPort;
import com.lowres.rag.api.port.RerankerPort;
import com.lowres.rag.api.port.RetrieverPort;

import java.util.List;

/**
 * 三个"成员已经交了代码"的假实现，供端口装配测试用。
 * <p>
 * 关键点：这几个类的形状就是成员1/2/3 真实交付时长成的样子 ——
 * 一个 `@Component implements XxxPort` 的实现类，或一个只提供 answer() 的 M3 服务类。
 * 测试断言的是"装配能不能自动把默认实现让开"，而不是这些假实现本身好不好。
 */
public final class FakePorts {

    private FakePorts() {
    }

    /** 假 M3 的证据类型：字段名与网关不同，顺序也不同，专验按名映射 */
    public record M3Evidence(String segId, String docId, String lang, String text,
                             String translation, double similarity) {
    }

    public enum M3Label {
        SUPPORT("support"), CONTRADICT("contradict"), UNSUPPORTED("unsupported");

        private final String code;

        M3Label(String code) {
            this.code = code;
        }

        public String code() {
            return code;
        }
    }

    public record M3Claim(String text, M3Label label, double score, String bestSegId, int start, int end) {
    }

    public record M3AnswerOutcome(String answer, List<Integer> citations, double confidence,
                                  List<M3Claim> claims, boolean abstained) {
    }

    /**
     * 假 M3 服务：只有一体化 answer()，没有 generateOnly。类名以 AnswerService 结尾，
     * 适配桥正是靠这个后缀在容器里认人。
     */
    public static class FakeM3AnswerService {

        public M3AnswerOutcome answer(String question, String lang, List<M3Evidence> evidences) {
            String segId = evidences.isEmpty() ? "none" : evidences.get(0).segId();
            return new M3AnswerOutcome("M3-SERVICE-ANSWER①", List.of(1), 0.80,
                    List.of(new M3Claim("M3-SERVICE-ANSWER", M3Label.SUPPORT, 0.90, segId, 0, 18)),
                    false);
        }
    }

    /** 假的"成员1 召回"：返回一条一眼能认出的段落 */
    public static class MarkerRetriever implements RetrieverPort {

        @Override
        public List<CandidateItem> retrieve(String q, int k) {
            return List.of(new CandidateItem("km-marker", "doc-kilimanjaro", "段来自真实召回实现",
                    "真实实现召回的段落", 0.88, "sw"));
        }
    }

    /** 假的"成员2 重排"：原序通过，不筛 */
    public static class PassReranker implements RerankerPort {

        @Override
        public RerankOutcome rerank(String q, List<CandidateItem> candidates) {
            List<Double> scores = candidates.stream().map(CandidateItem::score).toList();
            return new RerankOutcome(candidates, scores, 0.40, false);
        }
    }

    /** 假的"M3 直接实现端口"：答案带自己的标记，用来区分是不是走了适配桥 */
    public static class PortGenerator implements GeneratorPort {

        @Override
        public GeneratedAnswer generate(String q, String lang, List<EvidenceItem> evidence, String system) {
            return new GeneratedAnswer("M3-PORT-ANSWER①", List.of(1), 0.70, false, false);
        }
    }

    public static class PortChecker implements CheckerPort {

        @Override
        public List<ClaimItem> check(String answer, List<EvidenceItem> evidence) {
            return List.of(new ClaimItem("1", "M3-PORT-ANSWER", ClaimLabel.SUPPORT,
                    new ClaimSpan("km-marker", 0, 15), 0.85, "端口实现自己校验"));
        }
    }
}