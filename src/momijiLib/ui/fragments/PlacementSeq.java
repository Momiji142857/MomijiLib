package momijiLib.ui.fragments;

import arc.func.Boolf;
import arc.struct.Seq;
import mindustry.world.Block;

import java.util.Comparator;

/**
 * 建造菜单的结果列表.
 * <p>
 * {@link PlacementHook} 会把原版 {@code PlacementFragment} 的 {@code returnArray} 和
 * {@code returnArray2} 换成这个类型. 原版仍用自己的 predicate 调用 {@link #selectFrom},
 * 本类在保留原版筛选结果的前提下再剔除隐藏名单, 并在有排序数据时按自定义顺序重排.
 * <p>
 * 原版 {@code returnArray} 用于 {@code getByCategory()}; {@code returnArray2} 用于
 * {@code getUnlockedByCategory()}, 后者会在 {@code selectFrom()} 返回后再调用一次
 * {@code sort()} (原版传入的是可放置优先比较器).
 * <p>
 * 如果某个分类保存了排序名单, 本类会在 {@code selectFrom()} 末尾按保存的自定义顺序重排;
 * 未自定义或已重置的分类保持 {@code selectFrom()} 得到的 content 顺序. 之后原版
 * {@code getUnlockedByCategory()} 会再按可放置性稳定排序一次, 所以当前不可放置的方块
 * 在菜单里会临时排到后面, 但不会修改保存的顺序.
 *
 * @author Momiji142857 (with DeepSeek)
 * @see PlacementHook
 * @see PlacementConfig
 * @since 2026-12-15
 */
public class PlacementSeq extends Seq<Block>{
    /** 配置层比较器; 用于按保存的自定义顺序重排. */
    private static final Comparator<Block> orderComparator = PlacementConfig::compareOrder;

    /** 当前列表所属分类是否配置了自定义排序; 原版按分类调用 selectFrom, 列表内方块同属一类. */
    private boolean customOrderActive(){
        return size > 0 && PlacementConfig.hasCustomOrder(get(0).category);
    }

    /**
     * 复用当前实例: 清空后按原版 predicate 过滤 base, 剔除隐藏名单, 并在有排序数据时
     * 按保存的手工顺序重排. 原版随后可能再按可放置性 sort 一次.
     */
    @Override
    public Seq<Block> selectFrom(Seq<Block> base, Boolf<Block> predicate){
        clear();
        for(int i = 0; i < base.size; i++){
            Block block = base.get(i);
            if(predicate.get(block) && !PlacementConfig.isHidden(block)){
                add(block);
            }
        }
        if(customOrderActive()){
            super.sort(orderComparator);
        }
        return this;
    }
}
