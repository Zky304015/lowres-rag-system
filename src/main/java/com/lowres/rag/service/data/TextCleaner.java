package com.lowres.rag.service.data;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** NFC normalization, noise filtering and aligned-pair de-duplication. */
public class TextCleaner {

    public CleanResult clean(List<CorpusLoader.RawEntry> entries) {
        List<BilingualPair> cleaned = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        int duplicates = 0;
        int rejected = 0;

        for (CorpusLoader.RawEntry entry : entries) {
            BilingualPair pair = entry.pair();
            long line = entry.lineNumber();
            if (pair.sourceLang().equalsIgnoreCase(pair.targetLang())) {
                warnings.add("line " + line + ": source_lang 与 target_lang 不能相同");
                rejected++;
                continue;
            }
            String source = cleanText(pair.sourceText());
            String target = cleanText(pair.targetText());
            if (isNoise(source) || isNoise(target)) {
                warnings.add("line " + line + ": 空文本、无语义字符或纯 URL 噪声");
                rejected++;
                continue;
            }
            String key = duplicateKey(source) + "\u0001" + duplicateKey(target);
            if (!seen.add(key)) {
                warnings.add("line " + line + ": 重复对齐段，已跳过 " + pair.segId());
                duplicates++;
                continue;
            }
            cleaned.add(new BilingualPair(pair.docId(), pair.segId(), pair.sourceLang(), source,
                    pair.targetLang(), target));
        }

        int total = entries.size();
        double duplicateRate = total == 0 ? 0.0 : (double) duplicates / total;
        CleaningReport report = new CleaningReport(total, cleaned.size(), duplicates, rejected,
                duplicateRate, warnings);
        return new CleanResult(cleaned, report);
    }

    public String cleanText(String text) {
        if (text == null) {
            return "";
        }
        StringBuilder controlsRemoved = new StringBuilder();
        Normalizer.normalize(text, Normalizer.Form.NFC).codePoints()
                .filter(codePoint -> codePoint == '\n' || codePoint == '\r' || codePoint == '\t'
                        || !Character.isISOControl(codePoint))
                .forEach(codePoint -> controlsRemoved.appendCodePoint(codePoint == 0xFEFF ? ' ' : codePoint));
        return controlsRemoved.toString()
                .replaceAll("[\\p{Zs}\\t]+", " ")
                .replaceAll("\\s*\\R\\s*", " ")
                .replaceAll(" +", " ")
                .trim();
    }

    private boolean isNoise(String text) {
        if (text.isBlank() || text.matches("(?i)(?:https?://|www\\.)\\S+")) {
            return true;
        }
        return text.codePoints().noneMatch(Character::isLetterOrDigit);
    }

    private String duplicateKey(String text) {
        return text.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").trim();
    }

    public record CleaningReport(
            int total,
            int valid,
            int duplicates,
            int rejected,
            double duplicateRate,
            List<String> warnings
    ) {
        public CleaningReport {
            warnings = List.copyOf(warnings);
        }
    }

    public record CleanResult(List<BilingualPair> pairs, CleaningReport report) {
        public CleanResult {
            pairs = List.copyOf(pairs);
        }
    }
}

