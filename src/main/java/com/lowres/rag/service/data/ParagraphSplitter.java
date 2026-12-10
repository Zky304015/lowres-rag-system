package com.lowres.rag.service.data;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Combines aligned pairs into 200-400 code-point chunks without mixing documents. */
public class ParagraphSplitter {
    private final int minChars;
    private final int maxChars;

    public ParagraphSplitter() {
        this(200, 400);
    }

    public ParagraphSplitter(int minChars, int maxChars) {
        if (minChars <= 0 || maxChars < minChars) {
            throw new IllegalArgumentException("无效的段落长度范围");
        }
        this.minChars = minChars;
        this.maxChars = maxChars;
    }

    public SplitResult split(List<BilingualPair> pairs) {
        Map<String, List<BilingualPair>> groups = new LinkedHashMap<>();
        for (BilingualPair pair : pairs) {
            String key = pair.docId() + "\u0000" + pair.sourceLang() + "\u0000" + pair.targetLang();
            groups.computeIfAbsent(key, ignored -> new ArrayList<>()).add(pair);
        }

        List<BilingualPair> chunks = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        for (List<BilingualPair> group : groups.values()) {
            splitGroup(group, chunks, warnings);
        }
        return new SplitResult(chunks, warnings);
    }

    private void splitGroup(List<BilingualPair> group, List<BilingualPair> output, List<String> warnings) {
        StringBuilder source = new StringBuilder();
        StringBuilder target = new StringBuilder();
        String firstId = null;
        int sequence = 1;

        for (BilingualPair pair : group) {
            if (length(pair.sourceText()) > maxChars || length(pair.targetText()) > maxChars) {
                sequence = flush(output, warnings, group.get(0), source, target,
                        firstId, sequence);
                firstId = null;
                sequence = addOversized(pair, output, warnings, sequence);
                continue;
            }
            int sourceLength = length(source) + length(pair.sourceText()) + (source.isEmpty() ? 0 : 1);
            int targetLength = length(target) + length(pair.targetText()) + (target.isEmpty() ? 0 : 1);
            if (firstId != null && (sourceLength > maxChars || targetLength > maxChars)) {
                sequence = flush(output, warnings, group.get(0), source, target, firstId, sequence);
                firstId = null;
            }
            if (firstId == null) {
                firstId = pair.segId();
            }
            if (!source.isEmpty()) {
                source.append('\n');
                target.append('\n');
            }
            source.append(pair.sourceText());
            target.append(pair.targetText());
            if (length(source) >= minChars && length(target) >= minChars) {
                sequence = flush(output, warnings, group.get(0), source, target, firstId, sequence);
                firstId = null;
            }
        }
        flush(output, warnings, group.get(0), source, target, firstId, sequence);
    }

    private int flush(List<BilingualPair> output, List<String> warnings, BilingualPair template,
                      StringBuilder source, StringBuilder target, String firstId, int sequence) {
        if (firstId == null || source.isEmpty() || target.isEmpty()) {
            return sequence;
        }
        String id = firstId + "-chunk-" + sequence;
        BilingualPair chunk = template.withChunk(id, source.toString(), target.toString());
        output.add(chunk);
        warnShortOrLong(chunk, warnings);
        source.setLength(0);
        target.setLength(0);
        return sequence + 1;
    }

    private int addOversized(BilingualPair pair, List<BilingualPair> output,
                             List<String> warnings, int sequence) {
        int parts = Math.max(parts(pair.sourceText()), parts(pair.targetText()));
        if (Math.min(length(pair.sourceText()), length(pair.targetText())) < parts) {
            output.add(pair);
            warnings.add(pair.segId() + ": 双语文本长度差异过大，为避免错位保留超长对齐段");
            return sequence + 1;
        }
        List<String> sourceParts = splitText(pair.sourceText(), parts);
        List<String> targetParts = splitText(pair.targetText(), parts);
        for (int index = 0; index < parts; index++) {
            BilingualPair chunk = pair.withChunk(pair.segId() + "-part-" + sequence,
                    sourceParts.get(index), targetParts.get(index));
            output.add(chunk);
            warnShortOrLong(chunk, warnings);
            sequence++;
        }
        return sequence;
    }

    private List<String> splitText(String text, int parts) {
        int[] codePoints = text.codePoints().toArray();
        List<String> result = new ArrayList<>();
        int start = 0;
        for (int part = 1; part < parts; part++) {
            int ideal = (int) Math.round((double) codePoints.length * part / parts);
            int latest = codePoints.length - (parts - part);
            int end = nearestBoundary(codePoints, ideal, start + 1, latest);
            result.add(new String(codePoints, start, end - start).trim());
            start = end;
            while (start < codePoints.length && Character.isWhitespace(codePoints[start])) {
                start++;
            }
        }
        result.add(new String(codePoints, start, codePoints.length - start).trim());
        return result;
    }

    private int nearestBoundary(int[] text, int ideal, int earliest, int latest) {
        for (int distance = 0; distance <= 40; distance++) {
            for (int candidate : new int[]{ideal + distance, ideal - distance}) {
                if (candidate < earliest || candidate > latest) {
                    continue;
                }
                if (Character.isWhitespace(text[candidate - 1])
                        || Character.getType(text[candidate - 1]) == Character.OTHER_PUNCTUATION) {
                    return candidate;
                }
            }
        }
        return Math.max(earliest, Math.min(latest, ideal));
    }

    private int parts(String text) {
        return (int) Math.ceil((double) length(text) / maxChars);
    }

    private void warnShortOrLong(BilingualPair chunk, List<String> warnings) {
        int sourceLength = length(chunk.sourceText());
        int targetLength = length(chunk.targetText());
        if (sourceLength < minChars || targetLength < minChars
                || sourceLength > maxChars || targetLength > maxChars) {
            warnings.add(chunk.segId() + ": 边界段长度 source=" + sourceLength
                    + ", target=" + targetLength + "（短尾句或不可再分句可保留）");
        }
    }

    private int length(CharSequence text) {
        return Character.codePointCount(text, 0, text.length());
    }

    public record SplitResult(List<BilingualPair> chunks, List<String> warnings) {
        public SplitResult {
            chunks = List.copyOf(chunks);
            warnings = List.copyOf(warnings);
        }
    }
}

