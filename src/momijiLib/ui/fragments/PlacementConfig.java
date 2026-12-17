package momijiLib.ui.fragments;

import arc.Core;
import arc.struct.ObjectMap;
import arc.struct.ObjectSet;
import arc.struct.Seq;
import mindustry.Vars;
import mindustry.content.Blocks;
import mindustry.type.Category;
import mindustry.world.Block;
import mindustry.world.blocks.ConstructBlock;

/**
 * 建造菜单隐藏名单与排序配置的读写.
 * <p>
 * 隐藏名单和排序名单都以方块 {@code name} 保存到 {@code Core.settings}, 键名分别是
 * {@link #hiddenKey} 和 {@link #orderKey}; 读取时只映射当前 {@code content.blocks()}, 因此对应模组
 * 被移除后旧名字仍会保留. 两个键同时作为设置项的 name 注册, 设置页“恢复默认设置”会把它们一起删掉.
 * <p>
 * 排序名单只保存用户自定义过排序的分类; 未自定义或重置的分类按 content 顺序生成, 自定义分类
 * 完全按保存的手工顺序生成, 名单里未登记的新方块保持 content 顺序排在已登记方块之后.
 * 游戏内菜单显示前仍会按原版规则把当前不可放置的方块稳定排到后面, 这不改变保存的顺序.
 * <p>
 * 默认隐藏规则见 {@link #isDefaultHidden}: 空气、{@link ConstructBlock} 以及不能直接建造的方块,
 * 口径与官方 {@code BannedContentDialog} 一致.
 *
 * @author Momiji142857 (with DeepSeek)
 * @see PlacementHook
 * @see momijiLib.ui.dialogs.HiddenBlocksDialog
 * @see momijiLib.ui.dialogs.PlacementOrderDialog
 * @since 2026-12-15
 */
public class PlacementConfig{
    /** 隐藏建筑名单的设置键; 同时作为隐藏设置项的 name, 供原版“恢复默认设置”删除. */
    public static final String hiddenKey = "momiji-lib-placement-hidden";
    /** 排序名单的设置键; 同时作为排序设置项的 name, 供原版“恢复默认设置”删除. */
    public static final String orderKey = "momiji-lib-placement-order";

    /** 内存缓存, 存方块 name; null 表示尚未从设置读取. */
    private static ObjectSet<String> hiddenNames;
    /** 排序名单缓存, 存方块 name; null 表示尚未从设置读取. */
    private static Seq<String> orderNames;
    /** 排序名单到下标 (靠前优先) 的映射. */
    private static ObjectMap<String, Integer> orderRanks;
    /** 当前保存了自定义排序的分类, 由排序名单对当前 content 映射得到. */
    private static ObjectSet<Category> customOrderCategories;
    /** 隐藏名单/排序名单是否已成功从设置读取; 设置或内容不可用时保持 false, 供下次重试. */
    private static boolean hiddenLoaded, orderLoaded;

    /**
     * 默认隐藏规则: 空气、{@link ConstructBlock} 以及不能直接建造的方块.
     * 修改这里只影响以后生成的默认名单 (首次启动/恢复默认设置), 不会重算已有名单.
     */
    public static boolean isDefaultHidden(Block block){
        return block == Blocks.air || block instanceof ConstructBlock || !block.canBeBuilt();
    }

    /** 从设置读取隐藏名单和排序名单; 隐藏名单没有保存过时填入默认名单并保存. */
    public static void load(){
        reloadHiddenFromSettings();
        reloadOrderFromSettings();
    }

    /** 从设置读取隐藏名单; 从未保存过时生成默认名单并写入. */
    public static void reloadHiddenFromSettings(){
        if(Core.settings == null || Vars.content == null) return;

        if(Core.settings.has(hiddenKey)){
            hiddenNames = readHiddenNames();
        }else{
            hiddenNames = defaultHiddenNames();
            saveHiddenNames();
        }
        hiddenLoaded = true;
    }

    /** 从设置读取排序名单; 没有保存过时表示没有自定义顺序. */
    public static void reloadOrderFromSettings(){
        if(Core.settings == null || Vars.content == null) return;

        orderNames = Core.settings.has(orderKey) ? readOrderNames() : new Seq<>();
        rebuildOrderRanks();
        orderLoaded = true;
    }

    /** 当前分类是否保存了自定义排序名单. */
    public static boolean hasCustomOrder(Category category){
        ensureOrderLoaded();
        return customOrderCategories.contains(category);
    }

    /**
     * 保存排序名单. 重复名字会被忽略, 空名单会删除设置键.
     * 调用方只传入仍需自定义排序的分类.
     */
    public static void setOrderNames(Seq<String> names){
        ensureOrderLoaded();
        Seq<String> result = new Seq<>();
        ObjectSet<String> seen = new ObjectSet<>();

        for(String name : names){
            if(name != null && !seen.contains(name)){
                seen.add(name);
                result.add(name);
            }
        }

        orderNames = result;
        rebuildOrderRanks();
        if(orderNames.isEmpty()){
            Core.settings.remove(orderKey);
        }else{
            Core.settings.putJson(orderKey, String.class, orderNames);
        }
    }

    /**
     * 按当前自定义顺序返回某分类的全部方块; 未登记的方块保持 content 顺序排在已登记方块之后.
     * 该分类没有自定义排序时直接返回 content 顺序. 供排序面板生成工作副本.
     */
    public static Seq<Block> orderedBlocks(Category category){
        ensureOrderLoaded();
        Seq<Block> result = blocksInCategory(category);
        if(hasCustomOrder(category)){
            result.sort(PlacementConfig::compareOrder);
        }
        return result;
    }

    /** 按 content 顺序返回某分类的全部方块, 供排序面板恢复本分类默认顺序. */
    public static Seq<Block> defaultOrderedBlocks(Category category){
        return blocksInCategory(category);
    }

    /**
     * 自定义排序比较: 名单中靠前的排前面, 未登记方块保持传入的 content 顺序.
     * 供 {@link PlacementSeq} 在 selectFrom() 后按保存顺序重排.
     */
    public static int compareOrder(Block first, Block second){
        ensureOrderLoaded();
        Integer firstRank = orderRanks.get(first.name);
        Integer secondRank = orderRanks.get(second.name);

        if(firstRank != null && secondRank != null) return Integer.compare(firstRank, secondRank);
        if(firstRank != null) return -1;
        if(secondRank != null) return 1;
        // 两个方块都未登记; 返回 0 让稳定排序保持传入顺序.
        return 0;
    }

    /** 某个方块是否在隐藏名单中; 首次调用会懒加载配置. */
    public static boolean isHidden(Block block){
        ensureHiddenLoaded();
        return hiddenNames.contains(block.name);
    }

    /**
     * 用当前 content 中的方块对象覆盖隐藏名单中已知的方块;
     * content 中已经不存在的旧名字会保留, 避免模组暂时卸载后丢配置.
     * 调用后立即写入 {@code Core.settings}.
     */
    public static void setHiddenBlocks(ObjectSet<Block> blocks){
        ensureHiddenLoaded();

        ObjectSet<String> result = new ObjectSet<>();
        result.addAll(hiddenNames);

        if(Vars.content != null){
            for(Block block : Vars.content.blocks()){
                if(!blocks.contains(block)){
                    result.remove(block.name);
                }
            }
        }
        for(Block block : blocks){
            result.add(block.name);
        }

        hiddenNames = result;
        saveHiddenNames();
    }

    /** 返回当前 content 中存在且在隐藏名单中的方块; 供界面复制工作副本. */
    public static ObjectSet<Block> hiddenBlocks(){
        ensureHiddenLoaded();

        ObjectSet<Block> result = new ObjectSet<>();
        if(Vars.content == null) return result;

        for(Block block : Vars.content.blocks()){
            if(hiddenNames.contains(block.name)) result.add(block);
        }
        return result;
    }

    /** 排序配置首次使用前的懒加载; 设置/内容不可用时先退回空数据, 下次调用再重试. */
    private static void ensureOrderLoaded(){
        if(orderLoaded) return;
        reloadOrderFromSettings();
        if(!orderLoaded){
            orderNames = new Seq<>();
            orderRanks = new ObjectMap<>();
            customOrderCategories = new ObjectSet<>();
        }
    }

    /** 隐藏名单首次使用前的懒加载. */
    private static void ensureHiddenLoaded(){
        if(hiddenLoaded) return;
        reloadHiddenFromSettings();
        if(!hiddenLoaded){
            hiddenNames = new ObjectSet<>();
        }
    }

    /** 当前 content 中某分类的全部方块, 按 content 顺序. */
    private static Seq<Block> blocksInCategory(Category category){
        Seq<Block> result = new Seq<>();
        if(Vars.content == null) return result;

        for(Block block : Vars.content.blocks()){
            if(block.category == category) result.add(block);
        }
        return result;
    }

    /** 读取设置里的 JSON 方块名集合. */
    @SuppressWarnings("unchecked")
    private static ObjectSet<String> readHiddenNames(){
        return Core.settings.getJson(hiddenKey, ObjectSet.class, String.class, ObjectSet::new);
    }

    /** 读取设置里的排序名单. */
    @SuppressWarnings("unchecked")
    private static Seq<String> readOrderNames(){
        Seq<String> result = Core.settings.getJson(orderKey, Seq.class, String.class, Seq::new);
        return result == null ? new Seq<>() : result;
    }

    /** 根据排序名单重建名字到下标 (靠前优先) 的映射, 并标记哪些分类有自定义排序. */
    private static void rebuildOrderRanks(){
        orderRanks = new ObjectMap<>();
        for(int i = 0; i < orderNames.size; i++){
            orderRanks.put(orderNames.get(i), i);
        }

        customOrderCategories = new ObjectSet<>();
        if(Vars.content != null){
            for(Block block : Vars.content.blocks()){
                if(orderRanks.containsKey(block.name)){
                    customOrderCategories.add(block.category);
                }
            }
        }
    }

    /** 按 isDefaultHidden 生成默认名单, 只包含当前 content 中的方块. */
    private static ObjectSet<String> defaultHiddenNames(){
        ObjectSet<String> result = new ObjectSet<>();
        if(Vars.content == null) return result;

        for(Block block : Vars.content.blocks()){
            if(isDefaultHidden(block)) result.add(block.name);
        }
        return result;
    }

    /** 写入 Core.settings; 磁盘落盘由游戏设置自动保存机制统一处理. */
    private static void saveHiddenNames(){
        Core.settings.putJson(hiddenKey, String.class, hiddenNames);
    }
}
