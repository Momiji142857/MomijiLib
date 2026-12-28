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
 * 建造菜单的隐藏建筑名单与自定义排序配置.
 * 数据保存在 Core.settings 中, 缓存按需重新读取.
 */
public final class PlacementConfig{
    /** 自定义建造菜单总开关的设置键. */
    public static final String customBuildMenuKey = "momiji-lib-custom-build-menu";

    /** 隐藏建筑名单的设置键, 同时作为隐藏设置项的 name. */
    public static final String hiddenBlocksKey = "momiji-lib-placement-hidden";
    /** 隐藏建筑名单中的方块名缓存, null 表示尚未读取. */
    private static ObjectSet<String> hiddenBlockNames;

    /** 自定义排序名单的设置键, 同时作为排序设置项的 name. */
    public static final String customOrderKey = "momiji-lib-placement-order";
    /** 自定义排序名单缓存, 存方块内部名, null 表示尚未读取. */
    private static Seq<String> customOrderNames;
    /** 方块内部名到排序下标的映射. */
    private static final ObjectMap<String, Integer> customOrderRanks = new ObjectMap<>();
    /** 当前保存了自定义排序名单的分类. */
    private static final ObjectSet<Category> customOrderCategories = new ObjectSet<>();
    /** 上次同步设置时的帧号, 用于避免菜单重建时按分类重复检查. */
    private static long lastSyncFrame = -1;

    private PlacementConfig(){
    }

    /** 自定义建造菜单总开关是否开启. */
    public static boolean isCustomBuildMenuEnabled(){
        return Core.settings != null && Core.settings.getBool(customBuildMenuKey, false);
    }

    /** 从设置读取隐藏建筑名单和自定义排序名单, 隐藏建筑名单缺失时生成默认名单. */
    public static void load(){
        reloadHiddenBlocks();
        reloadCustomOrder();
    }

    /** 设置键被删除后, 重新检查两份缓存并恢复默认值. */
    public static void syncWithSettings(){
        if(Core.graphics != null) lastSyncFrame = Core.graphics.getFrameId();
        ensureHiddenLoaded();
        ensureOrderLoaded();
    }

    /** 同一帧内只同步一次设置, 供菜单重建时多个分类连续调用. */
    public static void syncWithSettingsOncePerFrame(){
        if(Core.graphics == null || Core.graphics.getFrameId() != lastSyncFrame){
            syncWithSettings();
        }
    }

    // 隐藏建筑名单

    /** 从设置读取隐藏建筑名单并刷新缓存, 没有保存过时生成默认名单并写入. */
    @SuppressWarnings("unchecked")
    private static void reloadHiddenBlocks(){
        if(Core.settings == null || Vars.content == null) return;

        if(Core.settings.has(hiddenBlocksKey)){
            hiddenBlockNames = Core.settings.getJson(hiddenBlocksKey, ObjectSet.class, String.class, ObjectSet::new);
            if(hiddenBlockNames == null) hiddenBlockNames = new ObjectSet<>();
        }else{
            hiddenBlockNames = new ObjectSet<>();
            for(Block block : Vars.content.blocks()){
                if(isDefaultHidden(block)) hiddenBlockNames.add(block.name);
            }
            writeHiddenNames();
        }
    }

    /** 缓存缺失或设置键被删除时重新读取隐藏建筑名单. */
    private static void ensureHiddenLoaded(){
        if(hiddenBlockNames != null && (Core.settings == null || Core.settings.has(hiddenBlocksKey))) return;

        reloadHiddenBlocks();
    }

    /** 把隐藏建筑名单写入设置. */
    private static void writeHiddenNames(){
        Core.settings.putJson(hiddenBlocksKey, String.class, hiddenBlockNames);
    }

    /** 默认隐藏空气, ConstructBlock 和不能直接建造的方块. */
    public static boolean isDefaultHidden(Block block){
        return block == Blocks.air || block instanceof ConstructBlock || !block.canBeBuilt();
    }

    /** 该方块是否在隐藏建筑名单中. */
    public static boolean isHidden(Block block){
        ensureHiddenLoaded();
        return isHiddenNoSync(block);
    }

    /** 调用方已同步配置时使用, 避免重复检查. */
    static boolean isHiddenNoSync(Block block){
        return hiddenBlockNames != null && hiddenBlockNames.contains(block.name);
    }

    /** 取得当前 content 中存在且在隐藏建筑名单中的方块副本. */
    public static ObjectSet<Block> getHiddenBlocks(){
        ensureHiddenLoaded();

        ObjectSet<Block> result = new ObjectSet<>();
        if(hiddenBlockNames == null || Vars.content == null) return result;

        for(Block block : Vars.content.blocks()){
            if(hiddenBlockNames.contains(block.name)) result.add(block);
        }
        return result;
    }

    /** 用给定集合更新隐藏建筑名单并写回设置, 保留当前 content 中不存在的旧方块名. */
    public static void saveHiddenBlocks(ObjectSet<Block> blocks){
        ensureHiddenLoaded();

        ObjectSet<String> result = new ObjectSet<>();
        if(hiddenBlockNames != null) result.addAll(hiddenBlockNames);

        // 移除本次不再隐藏的方块名
        if(Vars.content != null){
            for(Block block : Vars.content.blocks()){
                if(!blocks.contains(block)) result.remove(block.name);
            }
        }
        for(Block block : blocks){
            result.add(block.name);
        }

        hiddenBlockNames = result;
        writeHiddenNames();
    }

    // 自定义排序

    /** 从设置读取自定义排序名单并重建下标和分类缓存, 没有保存过时视为没有自定义排序. */
    @SuppressWarnings("unchecked")
    private static void reloadCustomOrder(){
        if(Core.settings == null || Vars.content == null) return;

        customOrderNames = Core.settings.has(customOrderKey)
                           ? Core.settings.getJson(customOrderKey, Seq.class, String.class, Seq::new)
                           : new Seq<>();
        if(customOrderNames == null) customOrderNames = new Seq<>();

        rebuildCustomOrderCaches();
    }

    /** 缓存缺失或设置键被删除时重新读取自定义排序名单. */
    private static void ensureOrderLoaded(){
        if(customOrderNames != null
                && (Core.settings == null || customOrderNames.isEmpty() || Core.settings.has(customOrderKey))){
            return;
        }

        reloadCustomOrder();
    }

    /** 根据自定义排序名单重建下标和分类缓存. */
    private static void rebuildCustomOrderCaches(){
        customOrderRanks.clear();
        customOrderCategories.clear();

        for(int i = 0; i < customOrderNames.size; i++){
            String name = customOrderNames.get(i);
            customOrderRanks.put(name, i);

            Block block = Vars.content.block(name);
            if(block != null && block.category != null){
                customOrderCategories.add(block.category);
            }
        }
    }

    /** 按传入顺序保存自定义排序名单并刷新缓存. 忽略 null 和重复名字, 结果为空时删除设置键. */
    public static void saveCustomOrder(Seq<String> names){
        ensureOrderLoaded();

        Seq<String> result = new Seq<>();
        ObjectSet<String> seen = new ObjectSet<>();

        for(String name : names){
            if(name != null && !seen.contains(name)){
                seen.add(name);
                result.add(name);
            }
        }

        customOrderNames = result;
        rebuildCustomOrderCaches();

        if(result.isEmpty()){
            Core.settings.remove(customOrderKey);
        }else{
            Core.settings.putJson(customOrderKey, String.class, result);
        }
    }

    /** 该分类是否保存了自定义排序. */
    public static boolean hasCustomOrder(Category category){
        ensureOrderLoaded();
        return hasCustomOrderNoSync(category);
    }

    /** 调用方已同步配置时使用, 避免重复检查. */
    static boolean hasCustomOrderNoSync(Category category){
        return customOrderCategories.contains(category);
    }

    /** 取得某分类的全部方块, 有自定义排序时按保存的顺序排列. */
    public static Seq<Block> getOrderedBlocks(Category category){
        ensureOrderLoaded();

        Seq<Block> result = collectBlocksInCategory(category);
        if(hasCustomOrderNoSync(category)){
            result.sort(PlacementConfig::compareCustomOrderNoSync);
        }
        return result;
    }

    /** 一次遍历得到所有分类的排序后工作副本. */
    public static ObjectMap<Category, Seq<Block>> getOrderedBlocksByCategory(){
        ensureOrderLoaded();

        ObjectMap<Category, Seq<Block>> result = new ObjectMap<>();
        for(Category category : Category.values()){
            result.put(category, new Seq<>());
        }

        if(Vars.content != null){
            for(Block block : Vars.content.blocks()){
                if(block.category == null) continue;
                Seq<Block> list = result.get(block.category);
                if(list != null) list.add(block);
            }
        }

        for(Category category : Category.values()){
            if(hasCustomOrderNoSync(category)){
                result.get(category).sort(PlacementConfig::compareCustomOrderNoSync);
            }
        }
        return result;
    }

    /** 按 content 原始顺序取得某分类的全部方块. */
    public static Seq<Block> getContentOrderedBlocks(Category category){
        return collectBlocksInCategory(category);
    }

    /** 按当前 content 顺序收集某分类的全部方块. */
    private static Seq<Block> collectBlocksInCategory(Category category){
        Seq<Block> result = new Seq<>();
        if(Vars.content == null) return result;

        for(Block block : Vars.content.blocks()){
            if(block.category == category) result.add(block);
        }
        return result;
    }

    /** 按保存的自定义顺序比较两个方块, 比较前会确保排序配置已同步. */
    public static int compareCustomOrder(Block first, Block second){
        ensureOrderLoaded();
        return compareCustomOrderNoSync(first, second);
    }

    /** 调用方已同步配置时使用, 避免重复检查. */
    static int compareCustomOrderNoSync(Block first, Block second){
        Integer firstRank = customOrderRanks.get(first.name);
        Integer secondRank = customOrderRanks.get(second.name);

        if(firstRank != null && secondRank != null){
            return Integer.compare(firstRank, secondRank);
        }
        if(firstRank != null) return -1;
        if(secondRank != null) return 1;

        // 两个都未登记, 返回 0 让稳定排序保持原 content 顺序.
        return 0;
    }
}
