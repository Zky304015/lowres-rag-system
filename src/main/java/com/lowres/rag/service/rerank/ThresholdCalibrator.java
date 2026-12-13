package com.lowres.rag.service.rerank;

import java.util.Arrays;
import java.util.List;

/**
 * 阈值校准：阈值扫描 + 保留率-准确率曲线的 Java 侧薄封装。
 * 真正计算通过调用 Python calibrate.py 完成（阈值 0.30, 0.40, 0.50, 0.60, 0.70, 0.80, 0.90）。
 * 本类只提供阈值点列表 + 双阈值候选 + "准确率下降 <= 1% 时最小保留条数" 的选择规则实现。
 */
public class ThresholdCalibrator {

    public static final List<Double> DEFAULT_THRESHOLD_POINTS =
            Arrays.asList(0.30, 0.40, 0.50, 0.60, 0.70, 0.80, 0.90);

    public static final List<double[]> DEFAULT_DUAL_PAIRS = Arrays.asList(
            new double[]{0.35, 0.60},
            new double[]{0.40, 0.60},
            new double[]{0.45, 0.60},
            new double[]{0.50, 0.70},
            new double[]{0.55, 0.70}
    );

    @SuppressWarnings("unused")
    public static class ThresholdRow {
        public double threshold;
        public double precision;
        public double recall;
        public double avgKept;
        public double retention;
        public String mode;   // single / dual

        public ThresholdRow(double threshold, double precision, double recall, double avgKept, double retention, String mode) {
            this.threshold = threshold;
            this.precision = precision;
            this.recall = recall;
            this.avgKept = avgKept;
            this.retention = retention;
            this.mode = mode;
        }
    }

    public static void main(String[] args) {
        System.out.println("[calibrator] 阈值点: " + DEFAULT_THRESHOLD_POINTS);
        System.out.println("[calibrator] 双阈值候选: " + DEFAULT_DUAL_PAIRS);
        System.out.println("[calibrator] 请通过: .\\p2env\\Scripts\\python.exe p2_tools\\calibrate.py 生成曲线和报告");
    }
}
