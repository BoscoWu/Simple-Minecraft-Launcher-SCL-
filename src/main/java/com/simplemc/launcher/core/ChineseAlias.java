package com.simplemc.launcher.core;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 中文模组名 → 英文名的映射。
 *
 * <p>Modrinth 的搜索只对项目标题做全文匹配，而绝大多数模组的标题是英文。
 * 所以搜「苹果皮」「旅行地图」直接返回 0 条，用户会以为搜索坏了。
 * 这里内置一份常见模组的中文叫法，搜索时先翻成英文再查。</p>
 *
 * <p>只做「翻译提示」，不改变用户输入的语义：如果翻译后仍无结果，
 * 会再按原文搜一次，保证不会比原来更差。</p>
 */
public final class ChineseAlias {

    private ChineseAlias() {}

    /** 常见模组 / 资源的中文名 → 英文搜索词 */
    private static final Map<String, String> MAP = new LinkedHashMap<>();

    static {
        // 性能优化类
        put("钠", "sodium");
        put("锂", "lithium");
        put("磷", "phosphor");
        put("氪", "krypton");
        put("铱", "iridium");
        put("镁", "magnesium");
        put("铷", "rubidium");
        put("钇", "yttrium");
        put("优化", "optimization");

        // 信息显示类
        put("苹果皮", "appleskin");
        put("玉", "jade");
        put("玉 🔍", "jade");
        put("旅行地图", "journeymap");
        put("小地图", "minimap");
        put("世界地图", "world map");
        put("物品管理器", "jei");
        put("物品管理", "jei");
        put("配方查看", "rei");
        put("耐久显示", "durability");
        put("血量显示", "health");
        put("更好的f3", "betterf3");
        put("信息显示", "info");

        // 大型内容模组
        put("机械动力", "create");
        put("匠魂", "tinkers construct");
        put("植物魔法", "botania");
        put("应用能源", "applied energistics");
        put("应用能源2", "applied energistics 2");
        put("工业时代", "industrial craft");
        put("工业时代2", "industrial craft 2");
        put("工业", "industrial");
        put("建筑", "buildcraft");
        put("热力膨胀", "thermal expansion");
        put("热力", "thermal");
        put("神秘时代", "thaumcraft");
        put("血魔法", "blood magic");
        put("星辉魔法", "astral sorcery");
        put("等价交换", "projecte");
        put("龙之研究", "draconic evolution");
        put("暮色森林", "twilight forest");
        put("天境", "the aether");
        put("虚无世界", "advent of ascension");
        put("潘马斯", "pams harvestcraft");
        put("无中生有", "ex nihilo");
        put("我的工厂", "minefactory");
        put("远程武器", "ranged weapons");

        // 实用类
        put("创世神", "worldedit");
        put("创世神插件", "worldedit");
        put("建筑魔杖", "building gadgets");
        put("精妙背包", "sophisticated backpacks");
        put("精妙核心", "sophisticated core");
        put("储物抽屉", "storage drawers");
        put("抽屉", "drawers");
        put("铁箱子", "iron chests");
        put("旅行者背包", "travelers backpack");
        put("背包", "backpack");
        put("坟墓", "gravestone");
        put("墓碑", "corail tombstone");
        put("死亡不掉落", "keep inventory");
        put("连锁挖矿", "vein mining");
        put("砍树", "treecapitator");
        put("自动钓鱼", "autofish");
        put("光影前置", "oculus");
        put("光影", "shaders");
        put("铷扩展", "rubidium extra");
        put("区块预加载", "chunk preloader");
        put("帧数优化", "fps");
        put("内存优化", "memory");
        put("实体优化", "entity culling");
        put("快速渲染", "fast render");
        put("平滑启动", "smooth boot");
        put("游戏内账号切换", "account switcher");

        // Fabric 生态
        put("织物", "fabric");
        put("织物api", "fabric api");
        put("结构", "structures");
        put("地形", "terralith");
        put("生物群系", "biomes");
        put("村庄", "villages");
        put("女仆", "touhou little maid");
        put("车万女仆", "touhou little maid");
        put("猫娘", "neko");
        put("时装", "cosmetic");
        put("皮肤", "skins");

        // 玩法类
        put("更多附魔", "more enchantments");
        put("附魔", "enchantment");
        put("农夫乐事", "farmers delight");
        put("厨房", "kitchen");
        put("食物", "food");
        put("农业", "farming");
        put("钓鱼", "fishing");
        put("枪械", "guns");
        put("武器", "weapons");
        put("盔甲", "armor");
        put("装备", "equipment");
        put("boss", "boss");
        put("地牢", "dungeon");
        put("副本", "dungeon");
        put("任务", "quests");
        put("商店", "shop");
        put("经济", "economy");
        put("权限", "permissions");
        put("保护", "protection");
        put("领地", "claims");
        put("反作弊", "anticheat");
        put("聊天", "chat");
        put("语音", "voice chat");
    }

    private static void put(String cn, String en) {
        MAP.put(cn.toLowerCase(), en);
    }

    /** 是否包含中日韩文字 */
    public static boolean hasCjk(String s) {
        if (s == null) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= 0x4E00 && c <= 0x9FFF) return true;   // 基本汉字
            if (c >= 0x3400 && c <= 0x4DBF) return true;   // 扩展 A
            if (c >= 0x3040 && c <= 0x30FF) return true;   // 日文假名
            if (c >= 0xAC00 && c <= 0xD7AF) return true;   // 韩文
        }
        return false;
    }

    /**
     * 把中文查询翻成英文搜索词。
     *
     * @return 英文查询；没有对应映射返回 null
     */
    public static String resolve(String query) {
        if (query == null) return null;
        String q = normalize(query);
        if (q.isEmpty()) return null;

        // 1. 整串直接命中
        String exact = MAP.get(q);
        if (exact != null) return exact;

        // 2. 去掉「模组 / 整合包 / 数据包」这类后缀再试
        for (String suffix : new String[]{"模组", "整合包", "数据包", "资源包",
                "光影包", "插件", "mod", "mods"}) {
            if (q.length() > suffix.length() && q.endsWith(suffix)) {
                String trimmed = q.substring(0, q.length() - suffix.length()).trim();
                String hit = MAP.get(trimmed);
                if (hit != null) return hit;
            }
        }

        // 3. 包含关系：查询里含有某个中文别名（取最长匹配，避免「钠」抢「钠扩展」）
        String best = null;
        String bestKey = "";
        for (var e : MAP.entrySet()) {
            if (e.getKey().length() > bestKey.length() && q.contains(e.getKey())) {
                bestKey = e.getKey();
                best = e.getValue();
            }
        }
        return best;
    }

    private static String normalize(String s) {
        return s.trim().toLowerCase()
                .replace(" ", "")
                .replace("\u3000", "");
    }
}
