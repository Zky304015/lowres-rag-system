package com.lowres.rag.api.port.m3;

import com.lowres.rag.api.dto.EvidenceItem;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 反射小工具：只为让网关能在「M3 的类还不存在」的时候把字段对上。
 * <p>
 * 为什么用反射而不是直接 import：M3 的代码不在本仓库，
 * 如果网关硬依赖 {@code VerifiedAnswerService}，那么编不过的就不是 M3 而是整个工程。
 * 反射让"他们的类叫什么、字段叫 segId 还是 bestSegId"都不影响我编译，
 * 等他们落地后由 {@link M3Bridge} 在运行期按名字对齐。
 * <p>
 * 读取顺序：record 同名方法 → getXxx() → isXxx() → 直接读字段，
 * 这样 record、Lombok 类、手写 POJO 三种写法都能吃到。
 */
final class M3Reflect {

    private M3Reflect() {
    }

    /** 按一串候选名取属性值，取不到返回 null；支持 "span.start" 这种一层嵌套 */
    static Object read(Object target, String... names) {
        if (target == null) {
            return null;
        }
        for (String name : names) {
            int dot = name.indexOf('.');
            if (dot > 0) {
                Object inner = read(target, name.substring(0, dot));
                Object nested = read(inner, name.substring(dot + 1));
                if (nested != null) {
                    return nested;
                }
                continue;
            }
            Object value = readFlat(target, name);
            if (value != null) {
                return value;
            }
        }
        return null;
    }

    private static Object readFlat(Object target, String name) {
        Class<?> type = target.getClass();
        for (String candidate : new String[]{name, "get" + capitalize(name), "is" + capitalize(name)}) {
            try {
                Method method = type.getMethod(candidate);
                method.setAccessible(true);
                return method.invoke(target);
            } catch (NoSuchMethodException ignored) {
                // 继续下一个候选
            } catch (Exception ignored) {
                return null;
            }
        }
        try {
            Field field = type.getDeclaredField(name);
            field.setAccessible(true);
            return field.get(target);
        } catch (Exception ignored) {
            return null;
        }
    }

    static String readString(Object target, String... names) {
        Object value = read(target, names);
        return value == null ? null : String.valueOf(value);
    }

    static double readDouble(Object target, double fallback, String... names) {
        Object value = read(target, names);
        if (value instanceof Number n) {
            return n.doubleValue();
        }
        if (value != null) {
            try {
                return Double.parseDouble(String.valueOf(value).trim());
            } catch (NumberFormatException ignored) {
                return fallback;
            }
        }
        return fallback;
    }

    static int readInt(Object target, int fallback, String... names) {
        Object value = read(target, names);
        if (value instanceof Number n) {
            return n.intValue();
        }
        if (value != null) {
            try {
                return Integer.parseInt(String.valueOf(value).trim());
            } catch (NumberFormatException ignored) {
                return fallback;
            }
        }
        return fallback;
    }

    static boolean readBoolean(Object target, boolean fallback, String... names) {
        Object value = read(target, names);
        if (value instanceof Boolean b) {
            return b;
        }
        if (value != null) {
            String text = String.valueOf(value).trim();
            if ("true".equalsIgnoreCase(text)) {
                return true;
            }
            if ("false".equalsIgnoreCase(text)) {
                return false;
            }
        }
        return fallback;
    }

    /** 取集合属性，兼容 List / 数组 / 单值 */
    static List<Object> readList(Object target, String... names) {
        return asList(read(target, names));
    }

    /** 把任意返回值摊平成 List：Iterable / 数组 / 单值 / null 都能处理 */
    static List<Object> asList(Object value) {
        if (value == null) {
            return List.of();
        }
        List<Object> result = new ArrayList<>();
        if (value instanceof Iterable<?> iterable) {
            iterable.forEach(result::add);
            return result;
        }
        if (value.getClass().isArray()) {
            int length = java.lang.reflect.Array.getLength(value);
            for (int i = 0; i < length; i++) {
                result.add(java.lang.reflect.Array.get(value, i));
            }
            return result;
        }
        result.add(value);
        return result;
    }

    /** 按名字找方法，arity 为参数个数 */
    static Method findMethod(Class<?> type, int arity, String... names) {
        for (String name : names) {
            for (Method method : type.getMethods()) {
                if (method.getName().equals(name) && method.getParameterCount() == arity) {
                    method.setAccessible(true);
                    return method;
                }
            }
        }
        return null;
    }

    /** 枚举/字符串统一取成小写码值：优先 code()，再 name() */
    static String codeOf(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof String s) {
            return s.trim().toLowerCase(Locale.ROOT);
        }
        if (value instanceof Enum<?> e) {
            Object code = read(e, "code", "value", "label");
            return code == null
                    ? e.name().toLowerCase(Locale.ROOT)
                    : String.valueOf(code).trim().toLowerCase(Locale.ROOT);
        }
        return String.valueOf(value).trim().toLowerCase(Locale.ROOT);
    }

    /**
     * 把我的 EvidenceItem 转成 M3 的证据类型。
     * 支持 record（按分量名构造）与 no-arg + setter 两种写法；
     * 如果 M3 直接复用我的 EvidenceItem，则原样返回，零转换。
     */
    static Object toTargetEvidence(EvidenceItem source, Class<?> targetType, String fieldName) throws Exception {
        if (targetType.isInstance(source)) {
            return source;
        }
        if (targetType.isRecord()) {
            RecordComponent[] components = targetType.getRecordComponents();
            Class<?>[] types = new Class<?>[components.length];
            Object[] args = new Object[components.length];
            for (int i = 0; i < components.length; i++) {
                types[i] = components[i].getType();
                args[i] = coerce(valueFor(source, components[i].getName()), types[i]);
            }
            Constructor<?> constructor = targetType.getDeclaredConstructor(types);
            constructor.setAccessible(true);
            return constructor.newInstance(args);
        }
        Object instance = targetType.getDeclaredConstructor().newInstance();
        for (String name : FIELD_NAMES) {
            Object value = valueFor(source, name);
            if (value == null) {
                continue;
            }
            String setter = "set" + capitalize(name);
            try {
                Method method = targetType.getMethod(setter, value.getClass());
                method.setAccessible(true);
                method.invoke(instance, value);
            } catch (Exception ignored) {
                // 该字段不存在或类型不符，跳过即可
            }
        }
        return instance;
    }

    private static final String[] FIELD_NAMES = {
            "segId", "docId", "lang", "text", "translation", "score", "rank"
    };

    /** 名字对不上时按语义映射：segmentId / documentId / content / zh 都能落到正确字段 */
    private static Object valueFor(EvidenceItem item, String name) {
        String key = name.toLowerCase(Locale.ROOT).replace("_", "");
        return switch (key) {
            case "segid", "segmentid", "segment", "id" -> item.segId();
            case "docid", "documentid", "document" -> item.docId();
            case "lang", "language" -> item.lang();
            case "text", "content", "original" -> item.text();
            case "translation", "translated", "zh", "target" -> item.translation();
            case "score", "similarity", "prob", "probability" -> item.score();
            case "rank", "index", "order", "position" -> item.rank();
            default -> null;
        };
    }

    private static Object coerce(Object value, Class<?> type) {
        if (value == null) {
            return type.isPrimitive() ? defaultOf(type) : null;
        }
        if (type.isInstance(value)) {
            return value;
        }
        String text = String.valueOf(value);
        if (type == String.class || type == Object.class || type == CharSequence.class) {
            return type == Object.class ? value : text;
        }
        try {
            if (type == double.class || type == Double.class) {
                return Double.parseDouble(text);
            }
            if (type == float.class || type == Float.class) {
                return Float.parseFloat(text);
            }
            if (type == int.class || type == Integer.class) {
                return (int) Double.parseDouble(text);
            }
            if (type == long.class || type == Long.class) {
                return (long) Double.parseDouble(text);
            }
            if (type == boolean.class || type == Boolean.class) {
                return Boolean.parseBoolean(text);
            }
        } catch (NumberFormatException ignored) {
            return defaultOf(type);
        }
        return value;
    }

    private static Object defaultOf(Class<?> type) {
        if (type == int.class) {
            return 0;
        }
        if (type == long.class) {
            return 0L;
        }
        if (type == double.class) {
            return 0.0;
        }
        if (type == float.class) {
            return 0.0f;
        }
        if (type == boolean.class) {
            return false;
        }
        if (type == char.class) {
            return '\0';
        }
        return null;
    }

    private static String capitalize(String name) {
        if (name == null || name.isEmpty()) {
            return name;
        }
        return Character.toUpperCase(name.charAt(0)) + name.substring(1);
    }
}