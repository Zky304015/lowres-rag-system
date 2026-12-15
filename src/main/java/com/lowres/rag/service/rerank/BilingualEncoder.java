package com.lowres.rag.service.rerank;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * 双语编码器：优先桥接 Python 侧 encoder.py；不可用时退化为词项 Jaccard 相似度。
 * 不依赖 pom.xml 中的 onnxruntime 或 python4j，保证独立可运行。
 *
 * 桥接方式：
 *   优先复用常驻编码进程 encoder_server.py（逐行 JSON）：Python 侧导入 torch /
 *   sentence-transformers 要 20s 以上，每次请求都起新进程必然超时；
 *   常驻进程不可用时退回一次性 ProcessBuilder + encoder.py 调用；
 *   两者都不可用才切换词面降级。
 */
public class BilingualEncoder {

    private static final Logger log = LoggerFactory.getLogger(BilingualEncoder.class);

    private static final int MAX_FAILS_BEFORE_FALLBACK = 3;

    private static final ExecutorService IO = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "bilingual-encoder-io");
        t.setDaemon(true);
        return t;
    });

    private final String pythonCmd;
    private final String encoderPy;
    private final String encoderServerPy;
    /** 常驻编码进程（模型只加载一次）。 */
    private Process worker;
    private BufferedWriter workerIn;
    private BufferedReader workerOut;
    private final Object workerLock = new Object();
    private volatile boolean fallbackMode = false;
    /** 连续失败次数：模型首次加载/下载可能超时，一次超时就永久降级会让语义检索彻底失效。 */
    private volatile int failStreak = 0;

    public BilingualEncoder() {
        this("python", "p2_tools/encoder.py", "p2_tools/encoder_server.py", false);
    }

    public BilingualEncoder(String pythonCmd, String encoderPy) {
        this(pythonCmd, encoderPy, "p2_tools/encoder_server.py", false);
    }

    /**
     * @param warmup 是否在后台预热编码进程（服务启动时用，避免首个请求承担 ~30s 冷启动）
     */
    public BilingualEncoder(String pythonCmd, String encoderPy, String encoderServerPy, boolean warmup) {
        this.pythonCmd = pythonCmd;
        this.encoderPy = encoderPy;
        this.encoderServerPy = encoderServerPy;
        Runtime.getRuntime().addShutdownHook(new Thread(this::closeWorker, "bilingual-encoder-shutdown"));
        if (warmup) {
            Thread t = new Thread(this::warmup, "bilingual-encoder-warmup");
            t.setDaemon(true);
            t.start();
        }
    }

    private void warmup() {
        long t0 = System.currentTimeMillis();
        float[][] r = encode(List.of("预热文本 warmup"), 180_000);
        if (r.length > 0) {
            log.info("语义编码进程预热完成，用时 {}ms（fallback={}）", System.currentTimeMillis() - t0, fallbackMode);
        }
    }

    public boolean isFallback() {
        return fallbackMode;
    }

    /** 批量编码，返回 row-major float array，每行是一条的 embedding。*/
    public float[][] encode(List<String> texts, int timeoutMs) {
        if (texts == null || texts.isEmpty()) {
            return new float[0][];
        }
        // 换行会被 stdin 协议当成两条文本，先压平
        texts = texts.stream()
                .map(s -> s == null ? "" : s.replace('\n', ' ').replace('\r', ' '))
                .collect(Collectors.toList());

        if (!fallbackMode) {
            float[][] res = new File(encoderServerPy).exists()
                    ? tryWorker(texts, timeoutMs)
                    : tryPython(texts, timeoutMs);
            if (res != null) {
                failStreak = 0;
                return res;
            }
            if (++failStreak >= MAX_FAILS_BEFORE_FALLBACK) {
                fallbackMode = true;
                log.warn("语义编码器连续 {} 次不可用，切换到词面降级（重启进程后重试）", failStreak);
            }
        }
        return lexicalEncode(texts);
    }

    private static final com.fasterxml.jackson.databind.ObjectMapper MAPPER =
            new com.fasterxml.jackson.databind.ObjectMapper();

    /**
     * 常驻编码进程：一次加载模型，之后每批编码只需几十毫秒。
     * 任一环节失败都返回 null，由调用方决定是否计一次失败。
     */
    private float[][] tryWorker(List<String> texts, int timeoutMs) {
        synchronized (workerLock) {
            if (!ensureWorker(timeoutMs)) {
                return null;
            }
            try {
                workerIn.write(MAPPER.writeValueAsString(Map.of("texts", texts)));
                workerIn.write('\n');
                workerIn.flush();

                final BufferedReader out = workerOut;
                String line = IO.submit(out::readLine)
                        .get(Math.max(500, timeoutMs), TimeUnit.MILLISECONDS);
                if (line == null) {
                    closeWorker();
                    return null;
                }
                com.fasterxml.jackson.databind.JsonNode node = MAPPER.readTree(line);
                if (!node.path("ok").asBoolean(false)) {
                    log.warn("编码进程返回错误：{}", node.path("error").asText(""));
                    return null;
                }
                com.fasterxml.jackson.databind.JsonNode emb = node.path("emb");
                if (!emb.isArray() || emb.size() != texts.size()) {
                    return null;
                }
                float[][] res = new float[emb.size()][];
                for (int i = 0; i < emb.size(); i++) {
                    com.fasterxml.jackson.databind.JsonNode row = emb.get(i);
                    float[] r = new float[row.size()];
                    for (int j = 0; j < row.size(); j++) {
                        r[j] = (float) row.get(j).asDouble();
                    }
                    res[i] = r;
                }
                return res;
            } catch (java.util.concurrent.TimeoutException e) {
                // 读响应超时后流已错位，必须杀掉进程重来，否则后续响应会串包
                log.warn("编码进程响应超时（{}ms），重启编码进程", timeoutMs);
                closeWorker();
                return null;
            } catch (Exception e) {
                closeWorker();
                return null;
            }
        }
    }

    /** 启动/复用常驻进程；返回前已经消费掉 ready 行。 */
    private boolean ensureWorker(int timeoutMs) {
        if (worker != null && worker.isAlive()) {
            return true;
        }
        try {
            ProcessBuilder pb = new ProcessBuilder(pythonCmd, "-u", encoderServerPy);
            // stderr 单独继承到控制台，避免脏数据混进 JSON 协议
            pb.redirectError(ProcessBuilder.Redirect.INHERIT);
            worker = pb.start();
            workerIn = new BufferedWriter(new OutputStreamWriter(worker.getOutputStream(), StandardCharsets.UTF_8));
            workerOut = new BufferedReader(new InputStreamReader(worker.getInputStream(), StandardCharsets.UTF_8));

            final BufferedReader out = workerOut;
            long deadline = System.currentTimeMillis() + Math.max(30_000, timeoutMs);
            while (true) {
                long remain = deadline - System.currentTimeMillis();
                if (remain <= 0) {
                    closeWorker();
                    return false;
                }
                String line = IO.submit(out::readLine).get(remain, TimeUnit.MILLISECONDS);
                if (line == null) {
                    closeWorker();
                    return false;
                }
                String trimmed = line.trim();
                if (!trimmed.startsWith("{")) {
                    continue; // 跳过模型加载日志等非协议行
                }
                try {
                    if (MAPPER.readTree(trimmed).path("ready").asBoolean(false)) {
                        log.info("语义编码进程已就绪：{}", trimmed);
                        return true;
                    }
                } catch (Exception ignored) {
                    // 不是 JSON，继续等
                }
            }
        } catch (Exception e) {
            log.warn("语义编码进程启动失败：{}", e.toString());
            closeWorker();
            return false;
        }
    }

    private void closeWorker() {
        try {
            if (workerIn != null) {
                workerIn.close();
            }
        } catch (IOException ignored) {
            // 进程可能已退出
        }
        try {
            if (workerOut != null) {
                workerOut.close();
            }
        } catch (IOException ignored) {
            // 进程可能已退出
        }
        if (worker != null) {
            worker.destroyForcibly();
        }
        worker = null;
        workerIn = null;
        workerOut = null;
    }

    private float[][] tryPython(List<String> texts, int timeoutMs) {
        Process p = null;
        StringBuilder sb = new StringBuilder();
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
            p = pb.start();
            final Process proc = p;

            // 边跑边读：先 waitFor 再读会在输出超过管道缓冲时死锁
            Thread reader = new Thread(() -> {
                try (BufferedReader br = new BufferedReader(
                        new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = br.readLine()) != null) {
                        synchronized (sb) {
                            sb.append(line).append('\n');
                        }
                    }
                } catch (IOException ignored) {
                    // 进程被强杀时读线程自然结束
                }
            }, "bilingual-encoder-reader");
            reader.setDaemon(true);
            reader.start();

            try (java.io.OutputStream writer = p.getOutputStream()) {
                for (String t : texts) {
                    writer.write(t.getBytes(StandardCharsets.UTF_8));
                    writer.write('\n');
                }
            }

            if (!p.waitFor(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                p.destroyForcibly();
                return null;
            }
            reader.join(1000L);
            if (p.exitValue() != 0) return null;

            String json = lastJsonArrayLine(sb.toString());
            if (json == null) return null;
            Object parsed = MAPPER.readValue(json, Object.class);
            @SuppressWarnings("unchecked")
            List<List<Number>> matrix = (List<List<Number>>) parsed;
            if (matrix == null || matrix.size() != texts.size()) return null;
            float[][] out = new float[matrix.size()][];
            for (int i = 0; i < matrix.size(); i++) {
                List<Number> row = matrix.get(i);
                float[] r = new float[row.size()];
                for (int j = 0; j < row.size(); j++) r[j] = row.get(j).floatValue();
                out[i] = r;
            }
            return out;
        } catch (Exception e) {
            if (p != null) p.destroyForcibly();
            return null;
        }
    }

    /**
     * encoder.py 会先往 stdout 打 "[encoder] loading ..." 这类日志（stderr 也被重定向进来），
     * 所以不能从第一个 '[' 开始截取——那样会把日志前缀拼进 JSON 导致解析必然失败，
     * 编码器就永久降级成词面匹配。这里从最后一行往前找，返回第一条真正能解析的 JSON 数组。
     */
    private static String lastJsonArrayLine(String output) {
        String[] lines = output.split("\n");
        for (int i = lines.length - 1; i >= 0; i--) {
            String line = lines[i].trim();
            if (!line.startsWith("[")) continue;
            try {
                MAPPER.readTree(line);
                return line;
            } catch (Exception ignored) {
                // 不是 JSON（比如日志行），继续往前找
            }
        }
        return null;
    }

    /** lexical fallback：拉丁文按词、中日韩按字二元组切分；权重 = (1+ln tf) × IDF，向量 L2 归一化。
     *  <p>不能只按空白切：中文没有空格，整句会变成一个 token，查询与候选永远不相等，
     *  于是所有中文候选恒得 0 分（旧实现的实际后果）。CJK 改切二元组后，
     *  中文候选才能拿到可比的相似度。</p>
     *  <p>再加 IDF 与亚线性 tf：纯 tf 余弦里"的/是/了"这类高频二元组与重复长句会主导内积，
     *  短块（往往正是答案所在句）得分被稀释，重排后正确段落反而掉出 keepN。
     *  IDF 在当前批次内计算——{@link #similarity} 保证查询与候选同批编码，坐标轴一致。</p>*/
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
        int n = texts.size();
        float[][] out = new float[n][vlist.size()];
        for (int j = 0; j < vlist.size(); j++) {
            String term = vlist.get(j);
            int df = 0;
            for (Map<String, Integer> m : bag) {
                if (m.containsKey(term)) df++;
            }
            double idf = Math.log((n + 1.0) / (df + 1.0)) + 1.0;
            for (int i = 0; i < n; i++) {
                int tf = bag.get(i).getOrDefault(term, 0);
                out[i][j] = tf == 0 ? 0f : (float) ((1.0 + Math.log(tf)) * idf);
            }
        }
        for (int i = 0; i < n; i++) {
            float norm = 0f;
            for (float v : out[i]) norm += v * v;
            if (norm > 0) {
                float inv = 1f / (float) Math.sqrt(norm);
                for (int j = 0; j < out[i].length; j++) out[i][j] *= inv;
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
        int qn = queries == null ? 0 : queries.size();
        int dn = docs == null ? 0 : docs.size();
        float[][] sim = new float[qn][dn];
        if (qn == 0 || dn == 0) {
            return sim;
        }
        // 必须一次编码：词面降级模式下的向量只在同一次调用内共享词表，
        // 分两次 encode 会得到两套不同的坐标轴，点积毫无意义（旧实现的实际后果）。
        List<String> all = new ArrayList<>(qn + dn);
        all.addAll(queries);
        all.addAll(docs);
        float[][] emb = encode(all, timeoutMs);
        if (emb.length != all.size()) {
            return sim;
        }
        for (int i = 0; i < qn; i++) {
            for (int j = 0; j < dn; j++) {
                sim[i][j] = dot(emb[i], emb[qn + j]);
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
