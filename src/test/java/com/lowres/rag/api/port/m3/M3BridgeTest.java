package com.lowres.rag.api.port.m3;

import com.lowres.rag.api.dto.ClaimItem;
import com.lowres.rag.api.dto.ClaimLabel;
import com.lowres.rag.api.dto.EvidenceItem;
import com.lowres.rag.api.port.GeneratorPort;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.GenericApplicationContext;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * M3 适配桥测试。
 * <p>
 * 这里用两个"假的 M3 服务"模拟真实会出现的两种形态，验证网关真的能按方法名自动选路：
 * 甲案（generateOnly + check 分段）、乙案（只有 answer 一体化）。
 * 断言的重点不是返回值好不好，而是"字段有没有对上"——
 * segId / bestSegId、confidence / score、citations 里的整数与角标，这类对不上在联调时最难查。
 */
class M3BridgeTest {

    // ===== 假 M3 的证据类型：字段名与网关不同，就是为了验证按名映射 =====

    public record FakeEvidence(String segId, String docId, String lang, String text,
                               String translation, double similarity) {
    }

    public enum FakeLabel {
        SUPPORT("support"), CONTRADICT("contradict"), UNSUPPORTED("unsupported");

        private final String code;

        FakeLabel(String code) {
            this.code = code;
        }

        public String code() {
            return code;
        }
    }

    public record FakeClaim(String text, FakeLabel label, double score, String bestSegId, int start, int end) {
    }

    // ===== 甲案：分段两件事 =====

    public record SeparateGenerated(String answer, List<Integer> citations, double confidence,
                                    boolean degraded, boolean abstained) {
    }

    public static class FakeVerifiedAnswerService {
        List<FakeEvidence> received = new ArrayList<>();

        public SeparateGenerated generateOnly(String q, String lang, List<FakeEvidence> evidences) {
            received = evidences;
            return new SeparateGenerated("海拔5895米①", List.of(1), 0.82, false, false);
        }

        public List<FakeClaim> check(String answer, List<FakeEvidence> evidences) {
            return List.of(new FakeClaim("海拔5895米", FakeLabel.SUPPORT, 0.91, "km-001", 0, 5));
        }
    }

    // ===== 乙案：一体化，生成结果里自带 claims，没有独立 check 方法 =====

    public record OneShotResult(String answer, List<Integer> citations, double confidence,
                                List<FakeClaim> claims, boolean abstained) {
    }

    public static class OneShotAnswerService {
        public OneShotResult answer(String q, String lang, List<FakeEvidence> evidences) {
            return new OneShotResult("该山位于坦桑尼亚②", List.of(2), 0.77,
                    List.of(new FakeClaim("该山位于坦桑尼亚", FakeLabel.SUPPORT, 0.88, "km-002", 0, 8)),
                    false);
        }
    }

    /** 只返回弃权文案、不置 abstained 标志的服务：考验弃权语义归一 */
    public static class SilentAbstainService {
        public OneShotResult answer(String q, String lang, List<FakeEvidence> evidences) {
            return new OneShotResult("现有资料不足以回答该问题。", List.of(), 0.1, List.of(), false);
        }
    }

    private M3Bridge bridgeFor(Class<?> serviceType) {
        GenericApplicationContext context = new GenericApplicationContext();
        context.registerBean("m3Service", serviceType);
        context.refresh();
        return new M3Bridge(context);
    }

    private List<EvidenceItem> evidence() {
        return List.of(new EvidenceItem("km-001", "doc-kilimanjaro", "sw",
                "Kilimanjaro ni mlima mrefu zaidi barani Afrika.", "乞力马扎罗山是非洲最高的山，海拔5895米。",
                0.91, 1));
    }

    @Test
    @DisplayName("甲案：有 generateOnly 时走分段，证据按名字转成他们的类型")
    void separateShape() {
        FakeVerifiedAnswerService fake = new FakeVerifiedAnswerService();
        GenericApplicationContext context = new GenericApplicationContext();
        context.registerBean("m3Service", FakeVerifiedAnswerService.class, () -> fake);
        context.refresh();
        M3Bridge bridge = new M3Bridge(context);

        GeneratorPort.GeneratedAnswer answer = bridge.generate("海拔多少米", "zh", evidence(), "ours");

        assertThat(answer.answer()).isEqualTo("海拔5895米①");
        assertThat(answer.citations()).containsExactly(1);
        assertThat(answer.confidence()).isEqualTo(0.82);
        assertThat(answer.abstained()).isFalse();

        // 证据真的被转换成了他们的 record，且字段没串位
        assertThat(fake.received).hasSize(1);
        FakeEvidence converted = fake.received.get(0);
        assertThat(converted.segId()).isEqualTo("km-001");
        assertThat(converted.translation()).isEqualTo("乞力马扎罗山是非洲最高的山，海拔5895米。");
        assertThat(converted.similarity()).isEqualTo(0.91);

        // 独立 check 方法存在时走它，bestSegId 映射成 span.segId，枚举 code() 映射成 label
        List<ClaimItem> claims = bridge.check("海拔5895米①", evidence());
        assertThat(claims).hasSize(1);
        assertThat(claims.get(0).label()).isEqualTo(ClaimLabel.SUPPORT);
        assertThat(claims.get(0).span().segId()).isEqualTo("km-001");
        assertThat(claims.get(0).score()).isEqualTo(0.91);
        assertThat(claims.get(0).id()).isEqualTo("1");
    }

    @Test
    @DisplayName("乙案：只有 answer 时走一体化，内嵌 claims 被复用而不是重复校验")
    void oneShotShape() {
        M3Bridge bridge = bridgeFor(OneShotAnswerService.class);

        GeneratorPort.GeneratedAnswer answer = bridge.generate("在哪", "zh", evidence(), "ours");
        assertThat(answer.answer()).isEqualTo("该山位于坦桑尼亚②");
        assertThat(answer.citations()).containsExactly(2);

        // 他们没提供 check 方法，但 answer() 里带了 claims —— 网关直接复用
        List<ClaimItem> claims = bridge.check("该山位于坦桑尼亚②", evidence());
        assertThat(claims).hasSize(1);
        assertThat(claims.get(0).span().segId()).isEqualTo("km-002");
        assertThat(claims.get(0).label()).isEqualTo(ClaimLabel.SUPPORT);
    }

    @Test
    @DisplayName("弃权：只给弃权文案不给标志位，也要判成弃权")
    void silentAbstain() {
        M3Bridge bridge = bridgeFor(SilentAbstainService.class);

        GeneratorPort.GeneratedAnswer answer = bridge.generate("索道几条", "zh", evidence(), "ours");

        assertThat(answer.abstained()).isTrue();
        assertThat(answer.answer()).contains("不足以");
    }

    @Test
    @DisplayName("找不到 M3 服务时给出可读的接入指引，而不是空指针")
    void missingServiceIsReadable() {
        GenericApplicationContext context = new GenericApplicationContext();
        context.registerBean("nothing", String.class, () -> "not-m3");
        context.refresh();
        M3Bridge bridge = new M3Bridge(context);

        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> bridge.generate("q", "zh", evidence(), "ours"))
                .hasMessageContaining("没有找到 M3");
    }
}