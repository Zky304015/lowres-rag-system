package com.lowres.rag.service.check;

/**
 * 断言结论三分类，与 {@code docs/接口契约.md} 中 /api/check 的 label 取值一致。
 */
public enum VerifyLabel {

    /** 证据明确支持。 */
    SUPPORT("support"),

    /** 证据给出相反取值（数字不一致、否定相反）。 */
    CONTRADICT("contradict"),

    /** 证据没有覆盖该事实。 */
    UNSUPPORTED("unsupported");

    private final String code;

    VerifyLabel(String code) {
        this.code = code;
    }

    public String code() {
        return code;
    }

    public static VerifyLabel fromCode(String code) {
        if (code == null) {
            return UNSUPPORTED;
        }
        String c = code.trim().toLowerCase();
        for (VerifyLabel v : values()) {
            if (v.code.equals(c)) {
                return v;
            }
        }
        return UNSUPPORTED;
    }
}