package com.lowres.rag.service.eval;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lowres.rag.config.AppProperties;
import com.lowres.rag.service.eval.model.EvalQuestion;
import com.lowres.rag.service.eval.model.EvalSet;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 评测集加载：
 * 1. 优先读 app.paths.eval-set 指向的 JSONL（由成员1 提供，字段 qid/question/lang/goldAnswer/goldSegIds/answerable）；
 * 2. 文件不存在时退回内置示例集，保证链路今天就能跑通、能出表。
 * <p>
 * 退回时会在日志里明确告警，避免把示例集的数字当成结论。
 */
@Component
public class EvalSetLoader {

    private static final Logger log = LoggerFactory.getLogger(EvalSetLoader.class);

    private final ObjectMapper mapper;
    private final AppProperties props;

    public EvalSetLoader(ObjectMapper mapper, AppProperties props) {
        this.mapper = mapper;
        this.props = props;
    }

    public EvalSet load(String setId) {
        String resolvedId = (setId == null || setId.isBlank()) ? "default" : setId;
        Path path = Path.of(props.getPaths().getEvalSet());
        if (Files.exists(path)) {
            EvalSet loaded = loadFromFile(resolvedId, path);
            log.info("评测集已加载：{}，{} 题，来自 {}", resolvedId, loaded.size(), path);
            return loaded;
        }
        log.warn("未找到评测集文件 {}，改用内置示例集（仅用于链路联调，数字不可作为结论）", path);
        return sampleSet(resolvedId);
    }

    private EvalSet loadFromFile(String setId, Path path) {
        List<EvalQuestion> questions = new ArrayList<>();
        List<String> lines;
        try {
            lines = Files.readAllLines(path, StandardCharsets.UTF_8);
        } catch (IOException e) {
            log.warn("读取评测集失败，改用内置示例集：{}", e.getMessage());
            return sampleSet(setId);
        }
        int lineNo = 0;
        for (String line : lines) {
            lineNo++;
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                continue;
            }
            try {
                JsonNode node = mapper.readTree(trimmed);
                List<String> goldSegIds = new ArrayList<>();
                JsonNode segNode = node.path("goldSegIds");
                if (segNode.isArray()) {
                    segNode.forEach(item -> goldSegIds.add(item.asText()));
                }
                questions.add(new EvalQuestion(
                        node.path("qid").asText("q-" + lineNo),
                        node.path("question").asText(""),
                        node.path("lang").asText("zh"),
                        node.path("goldAnswer").asText(""),
                        goldSegIds,
                        node.path("answerable").asBoolean(true)
                ));
            } catch (Exception e) {
                log.warn("评测集第 {} 行解析失败，已跳过：{}", lineNo, e.getMessage());
            }
        }
        if (questions.isEmpty()) {
            log.warn("评测集文件为空，改用内置示例集");
            return sampleSet(setId);
        }
        return new EvalSet(setId, questions);
    }

    /**
     * 内置示例集：两种提问语种（zh 提问乞力马扎罗、am 提问拉利贝拉），
     * 共 6 题可答 + 3 题不可答。加 am 那一组是为了让 E4 跨语言迁移有对比对象——
     * 只有一种语种时 E4 只能给单语基线，说不出"迁移"两个字。
     */
    private EvalSet sampleSet(String setId) {
        List<EvalQuestion> questions = List.of(
                new EvalQuestion("q-001", "乞力马扎罗山海拔多少米？", "zh",
                        "5895米", List.of("km-001", "km-003"), true),
                new EvalQuestion("q-002", "乞力马扎罗山位于哪个国家？", "zh",
                        "坦桑尼亚", List.of("km-002"), true),
                new EvalQuestion("q-003", "谁在1889年首次登顶乞力马扎罗山？", "zh",
                        "汉斯·迈耶", List.of("km-004"), true),
                new EvalQuestion("q-004", "乞力马扎罗国家公园哪一年建立？", "zh",
                        "1977年", List.of("km-006"), true),
                new EvalQuestion("q-005", "乞力马扎罗山山顶的标准气压是多少百帕？", "zh",
                        "", List.of(), false),
                new EvalQuestion("q-006", "乞力马扎罗山共有几条观光索道？", "zh",
                        "", List.of(), false),
                // 阿姆哈拉语提问：让 E4 有第二个语种可比。
                // 金标准按"关键事实"给，不按 mock 生成的整句给 ——
                // 否则等于拿生成器的输出当答案，指标会虚高。mock 下 EM 为 0 属预期。
                new EvalQuestion("q-007", "ላሊበላ የሚገኘው የት ነው?", "am",
                        "埃塞俄比亚", List.of("ll-001"), true),
                new EvalQuestion("q-008", "በላሊበላ ስንት አብያተ ክርስቲያናት አሉ?", "am",
                        "十一座", List.of("ll-003"), true),
                new EvalQuestion("q-009", "የላሊበላ አብያተ ክርስቲያናት ቁመት ስንት ነው?", "am",
                        "", List.of(), false)
        );
        return new EvalSet(setId, questions);
    }
}