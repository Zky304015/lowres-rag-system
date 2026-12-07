package com.lowres.rag.api.port.mock;

import java.util.List;

/**
 * Mock 语料：斯瓦希里语（sw）+ 中文对照，题材为乞力马扎罗山。
 * <p>
 * 只用于结构联调，不代表真实知识库。真实语料由成员1 导入 data/raw 后经 IngestTool 产出。
 * 段号 km-00x 为主题段（会被重排保留），tz-0xx 为噪声段（应被阈值过滤）。
 */
final class MockCorpus {

    private MockCorpus() {
    }

    record Seg(String segId, String docId, String lang, String text, String translation, double baseScore) {
    }

    static final List<Seg> SEGMENTS = List.of(
            new Seg("km-001", "doc-kilimanjaro", "sw",
                    "Kilimanjaro ni mlima mrefu zaidi barani Afrika, wenye kimo cha mita 5,895 juu ya usawa wa bahari.",
                    "乞力马扎罗山是非洲最高的山，海拔5895米。", 0.91),
            new Seg("km-002", "doc-kilimanjaro", "sw",
                    "Mlima huo upo kaskazini-mashariki mwa Tanzania, karibu na mpaka wa Kenya.",
                    "该山位于坦桑尼亚东北部，靠近肯尼亚边境。", 0.86),
            new Seg("km-003", "doc-kilimanjaro", "sw",
                    "Kilele cha Uhuru ni kilele kikuu cha Kilimanjaro, chenye kimo cha mita 5,895.",
                    "乌胡鲁峰是乞力马扎罗的主峰，海拔5895米。", 0.79),
            new Seg("km-004", "doc-kilimanjaro", "sw",
                    "Mnamo 1889, Hans Meyer alikuwa mtu wa kwanza kufika kileleni cha Kilimanjaro.",
                    "1889年，汉斯·迈耶成为首位登顶乞力马扎罗的人。", 0.72),
            new Seg("km-005", "doc-kilimanjaro", "sw",
                    "Barafu ya Kilimanjaro imepungua kwa zaidi ya asilimia 80 katika karne moja iliyopita.",
                    "乞力马扎罗的冰川在过去一百年减少了八成以上。", 0.68),
            new Seg("km-006", "doc-kilimanjaro", "sw",
                    "Hifadhi ya taifa ya Kilimanjaro ilianzishwa mwaka 1977.",
                    "乞力马扎罗国家公园建于1977年。", 0.64),
            new Seg("km-007", "doc-kilimanjaro", "sw",
                    "Njia za kupanda zinazojulikana ni Marangu, Machame na Lemosho.",
                    "主要登山路线有马兰古线、马查梅线和莱莫绍线。", 0.61),
            new Seg("km-008", "doc-kilimanjaro", "sw",
                    "Hali ya hewa ya mlima hubadilika kutoka msitu wa mvua hadi jangwa la barafu.",
                    "山体气候从雨林带过渡到高山寒漠带。", 0.57),
            new Seg("tz-001", "doc-tanzania", "sw",
                    "Serengeti ni mbuga maarufu kwa uhamaji wa nyumbu kila mwaka.",
                    "塞伦盖蒂以每年角马大迁徙闻名。", 0.34),
            new Seg("tz-002", "doc-tanzania", "sw",
                    "Zanzibar ni kisiwa kinachojulikana kwa viungo na ufuo mweupe.",
                    "桑给巴尔岛以香料和白色沙滩闻名。", 0.31),
            new Seg("tz-003", "doc-tanzania", "sw",
                    "Kahawa ni zao kuu la mauzo ya nje nchini Tanzania.",
                    "咖啡是坦桑尼亚主要出口作物。", 0.29),
            new Seg("tz-004", "doc-tanzania", "sw",
                    "Lugha ya Kiswahili huzungumzwa na zaidi ya watu milioni 200.",
                    "斯瓦希里语使用人口超过两亿。", 0.27),
            new Seg("tz-005", "doc-tanzania", "sw",
                    "Dar es Salaam ni jiji kubwa zaidi nchini Tanzania.",
                    "达累斯萨拉姆是坦桑尼亚最大城市。", 0.24),
            new Seg("tz-006", "doc-tanzania", "sw",
                    "Ziwa Victoria ni ziwa kubwa zaidi Afrika kwa eneo.",
                    "维多利亚湖是非洲面积最大的湖。", 0.22),
            new Seg("tz-007", "doc-tanzania", "sw",
                    "Tanzania ilipata uhuru wake mwaka 1961.",
                    "坦桑尼亚于1961年获得独立。", 0.20),
            new Seg("tz-008", "doc-tanzania", "sw",
                    "Watalii hupanda mlima kwa siku tano hadi tisa.",
                    "游客登顶通常需要五到九天。", 0.18),
            new Seg("tz-009", "doc-tanzania", "sw",
                    "Kili ni jina la utani la mlima Kilimanjaro.",
                    "Kili 是乞力马扎罗山的昵称。", 0.16),
            new Seg("tz-010", "doc-tanzania", "sw",
                    "Mvua kubwa hunyesha kati ya Machi na Mei.",
                    "大雨季集中在三月到五月。", 0.14),
            new Seg("tz-011", "doc-tanzania", "sw",
                    "Mji wa Moshi uko chini ya mlima Kilimanjaro.",
                    "莫希镇位于乞力马扎罗山脚下。", 0.12),
            new Seg("tz-012", "doc-tanzania", "sw",
                    "Asilimia tisini ya watalii hupita mji wa Arusha.",
                    "九成游客会经过阿鲁沙市。", 0.10)
    );

    /** 按段号取段，取不到返回 null */
    static Seg find(String segId) {
        return SEGMENTS.stream().filter(s -> s.segId().equals(segId)).findFirst().orElse(null);
    }
}