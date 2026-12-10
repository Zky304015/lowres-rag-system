package com.lowres.rag.service.data;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Reads aligned bilingual records from strict UTF-8 JSONL. */
public class CorpusLoader {
    private static final String[] FIELDS = {
            "doc_id", "seg_id", "source_lang", "source_text", "target_lang", "target_text"
    };

    private final ObjectMapper objectMapper;

    public CorpusLoader() {
        this(new ObjectMapper());
    }

    public CorpusLoader(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public LoadResult load(Path input) throws IOException {
        final String content;
        try {
            content = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(Files.readAllBytes(input)))
                    .toString();
        } catch (CharacterCodingException exception) {
            throw new IOException("文件不是有效 UTF-8: " + input, exception);
        }

        List<RawEntry> entries = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        int dataLines = 0;
        String[] lines = content.split("\\R", -1);
        for (int index = 0; index < lines.length; index++) {
            String line = lines[index].trim();
            if (line.isEmpty()) {
                continue;
            }
            dataLines++;
            int lineNumber = index + 1;
            try {
                JsonNode node = objectMapper.readTree(line);
                List<String> invalidFields = invalidFields(node);
                if (!invalidFields.isEmpty()) {
                    warnings.add("line " + lineNumber + ": 字段缺失、非字符串或标识为空 " + invalidFields);
                    continue;
                }
                entries.add(new RawEntry(lineNumber, new BilingualPair(
                        node.get("doc_id").textValue(),
                        node.get("seg_id").textValue(),
                        node.get("source_lang").textValue(),
                        node.get("source_text").textValue(),
                        node.get("target_lang").textValue(),
                        node.get("target_text").textValue())));
            } catch (Exception exception) {
                warnings.add("line " + lineNumber + ": JSON 解析失败: " + exception.getMessage());
            }
        }
        return new LoadResult(dataLines, entries, warnings);
    }

    private List<String> invalidFields(JsonNode node) {
        if (node == null || !node.isObject()) {
            return List.of("整行必须是 JSON 对象");
        }
        List<String> invalid = new ArrayList<>();
        for (String field : FIELDS) {
            JsonNode value = node.get(field);
            if (value == null || !value.isTextual()) {
                invalid.add(field);
            } else if (!field.endsWith("text") && value.textValue().isBlank()) {
                invalid.add(field);
            }
        }
        return invalid;
    }

    public record RawEntry(long lineNumber, BilingualPair pair) {
    }

    public record LoadResult(int dataLines, List<RawEntry> entries, List<String> warnings) {
        public LoadResult {
            entries = List.copyOf(entries);
            warnings = List.copyOf(warnings);
        }
    }
}

