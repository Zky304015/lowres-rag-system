package com.lowres.rag.service.rerank;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 双语编码器：优先桥接 Python 侧 encoder.py；不可用时退化为词项 Jaccard 相似度。
 * 不依赖 pom.xml 中的 onnxruntime 或 python4j，保证独立可运行。
 *
 * 桥接方式：
 *   ProcessBuilder 调用 p2env 下的 python，输出 embedding JSON（列向量拼接的 L2 norm 结果）。
 *   若 python 不可用 / encoder.py 缺失 / 运行超时，则切换到 lexical fallback。
 */
public class BilingualEncoder {

    private final String pythonCmd;
    private final String encoderPy;
    private volatile boolean fallbackMode = false;

    public BilingualEncoder() {
        this("python", "p2_tools/encoder.py");
    }

    public BilingualEncoder(String pythonCmd, String encoderPy) {
        this.pythonCmd = pythonCmd;
        this.encoderPy = encoderPy;
    }

    public boolean isFallback() {
        return fallbackMode;
    }

    /** 批量编码，返回 row-major float array，每行是一条的 embedding。*/
    public float[][] encode(List<String> texts, int timeoutMs) {
        if (texts == null || texts.isEmpty()) {
            return new float[0][];
        }
        texts = texts.stream().map(s -> s == null ? "" : s).collect(Collectors.toList());

        if (!fallbackMode) {
            float[][] res = tryPython(texts, timeoutMs);
            if (res != null) return res;
            fallbackMode = true;
        }
        return lexicalEncode(texts);
    }

    private float[][] tryPython(List<String> texts, int timeoutMs) {
        try {
            File py = new File(encoderPy);
            if (!py.exists()) return null;

            String[] cmd = new String[]{
                pythonCmd, "-c",
                "import sys,json; sys.path.insert(0,'.'); "
                    + "from p2_tools.encoder import BilingualEncoder; "
                    + "enc=BilingualEncoder(); "
                    + "data=[l.rstrip('\\n') for l in sys.stdin.readlines()]; "
                    + "emb=enc.encode(data); "
                    + "print(json.dumps(emb.tolist()))"
            };

            ProcessBuilder pb = new ProcessBuilder(cmd);
            pb.redirectErrorStream(true);
            Process p = pb.start();
            try (var writer = p.getOutputStream()) {
                for (String t : texts) {
                    writer.write((t == null ? "" : t).getBytes(StandardCharsets.UTF_8));
                    writer.write('\n');
                }
            }
            p.waitFor(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS);
            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) sb.append(line);
            }
            int idx = sb.indexOf("[");
            if (idx < 0) return null;
            String json = sb.substring(idx);
            Object parsed = new com.fasterxml.jackson.databind.ObjectMapper().readValue(json, Object.class);
            @SuppressWarnings("unchecked")
            List<List<Number>> matrix = (List<List<Number>>) parsed;
            float[][] out = new float[matrix.size()][];
            for (int i = 0; i < matrix.size(); i++) {
                List<Number> row = matrix.get(i);
                float[] r = new float[row.size()];
                for (int j = 0; j < row.size(); j++) r[j] = row.get(j).floatValue();
                out[i] = r;
            }
            return out;
        } catch (Exception e) {
            return null;
        }
    }

    /** lexical fallback：拉丁文按词、中日韩按字二元组切分；向量 L2 归一化，相似度 = 余弦（等价 Jaccard）。
     *  <p>不能只按空白切：中文没有空格，整句会变成一个 token，查询与候选永远不相等，
     *  于是所有中文候选恒得 0 分（旧实现的实际后果）。CJK 改切二元组后，
     *  中文候选才能拿到可比的相似度。</p>*/
    private float[][] lexicalEncode(List<String> texts) {
        List<Map<String, Integer>> bag = new ArrayList<>();
        java.util.Set<String> vocab = new java.util.HashSet<>();
        for (String t : texts) {
            List<String> toks = tokenize(t);
            Map<String, Integer> m = new HashMap<>();
            for (String tk : toks) {
                if (!tk.isEmpty()) {
                    m.merge(tk, 1, Integer::sum);
                    vocab.add(tk);
                }
            }
            bag.add(m);
        }
        List<String> vlist = new ArrayList<>(vocab);
        float[][] out = new float[texts.size()][vlist.size()];
        for (int i = 0; i < texts.size(); i++) {
            Map<String, Integer> m = bag.get(i);
            float norm = 0f;
            for (int j = 0; j < vlist.size(); j++) {
                out[i][j] = m.getOrDefault(vlist.get(j), 0).floatValue();
                norm += out[i][j] * out[i][j];
            }
            if (norm > 0) {
                float inv = 1f / (float) Math.sqrt(norm);
                for (int j = 0; j < vlist.size(); j++) out[i][j] *= inv;
            }
        }
        return out;
    }

    /**
     * 混合分词：拉丁字母/数字连续段算一个词，CJK 连续段切成"字 + 相邻二元组"。
     * 二元组是中文在没有分词器时最稳的近似，也保证"乞力马扎罗"与"乞力马扎罗山"有交集。
     */
    static List<String> tokenize(String text) {
        List<String> tokens = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            return tokens;
        }
        StringBuilder latin = new StringBuilder();
        StringBuilder cjk = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (isCjk(c)) {
                flushLatin(latin, tokens);
                cjk.append(c);
            } else if (Character.isLetterOrDigit(c)) {
                flushCjk(cjk, tokens);
                latin.append(Character.toLowerCase(c));
            } else {
                flushLatin(latin, tokens);
                flushCjk(cjk, tokens);
            }
        }
        flushLatin(latin, tokens);
        flushCjk(cjk, tokens);
        return tokens;
    }

    private static void flushLatin(StringBuilder latin, List<String> tokens) {
        if (latin.length() > 0) {
            tokens.add(latin.toString());
            latin.setLength(0);
        }
    }

    private static void flushCjk(StringBuilder cjk, List<String> tokens) {
        if (cjk.length() == 1) {
            tokens.add(cjk.toString());
        } else if (cjk.length() > 1) {
            for (int i = 0; i + 1 < cjk.length(); i++) {
                tokens.add(cjk.substring(i, i + 2));
            }
        }
        cjk.setLength(0);
    }

    private static boolean isCjk(char c) {
        return (c >= 0x4E00 && c <= 0x9FFF)     // 基本汉字
                || (c >= 0x3400 && c <= 0x4DBF)  // 扩展 A
                || (c >= 0x3040 && c <= 0x30FF)  // 日文假名
                || (c >= 0xAC00 && c <= 0xD7AF); // 韩文
    }

    /** 批量余弦相似度：sim[i][j] 为 query i 与 doc j 的相似度 */
    public float[][] similarity(List<String> queries, List<String> docs, int timeoutMs) {
        float[][] qe = encode(queries, timeoutMs);
        float[][] de = encode(docs, timeoutMs);
        float[][] sim = new float[qe.length][de.length];
        for (int i = 0; i < qe.length; i++) {
            for (int j = 0; j < de.length; j++) {
                sim[i][j] = dot(qe[i], de[j]);
            }
        }
        return sim;
    }

    private static float dot(float[] a, float[] b) {
        int n = Math.min(a.length, b.length);
        float s = 0f;
        for (int i = 0; i < n; i++) s += a[i] * b[i];
        return s;
    }
}
