package momijiLib.ui.fragments;

import arc.func.Boolf;
import arc.struct.Seq;
import mindustry.type.Category;
import mindustry.world.Block;

import static momijiLib.LibLoad.testLog;

/**
 * 建造菜单列表缓存.
 * 在名称谓词筛选后应用隐藏建筑名单和自定义排序.
 */
public class PlacementSeq extends Seq<Block>{
    @Override
    public Seq<Block> selectFrom(Seq<Block> base, Boolf<Block> predicate){
        clear();

        boolean enabled = PlacementConfig.isCustomBuildMenuEnabled();
        if(enabled) PlacementConfig.syncWithSettingsOncePerFrame();

        Category category = null;
        int matched = 0;
        int hidden = 0;

        for(int i = 0; i < base.size; i++){
            Block block = base.get(i);
            if(!predicate.get(block)) continue;

            matched++;
            if(category == null) category = block.category;

            if(enabled && PlacementConfig.isHiddenNoSync(block)){
                hidden++;
                continue;
            }
            add(block);
        }

        boolean sorted = false;
        if(enabled && size > 0 && PlacementConfig.hasCustomOrderNoSync(get(0).category)){
            sort(PlacementConfig::compareCustomOrderNoSync);
            sorted = true;
        }

        if(hidden > 0 || sorted){
            testLog(PlacementSeq.class, "筛选 @: 匹配 @, 隐藏 @, 保留 @, 排序 @",
                    category, matched, hidden, size, sorted);
        }
        return this;
    }
}
