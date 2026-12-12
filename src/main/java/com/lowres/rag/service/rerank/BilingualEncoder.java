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

    /** lexical fallback：每个文本按空白分词，词项出现则 1 否则 0；向量再做 L2 归一化。
     *  相似度 = Jaccard，保证有界且单调。*/
    private float[][] lexicalEncode(List<String> texts) {
        List<Map<String, Integer>> bag = new ArrayList<>();
        java.util.Set<String> vocab = new java.util.HashSet<>();
        for (String t : texts) {
            String[] toks = t.toLowerCase().split("\\s+");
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
