package momijiLib.type.world.blocks.defense;

import arc.math.Mathf;
import arc.util.Time;
import arc.util.Tmp;
import mindustry.graphics.Drawf;
import mindustry.logic.Ranged;
import mindustry.world.blocks.defense.OverdriveProjector;
import mindustry.world.blocks.defense.RegenProjector;
import mindustry.world.consumers.ConsumeItems;
import mindustry.world.meta.Stat;
import mindustry.world.meta.StatUnit;
import mindustry.world.meta.StatValues;

import static mindustry.Vars.*;

/**
 * 正方形范围的超速投影，除范围外与 {@link OverdriveProjector} 相同。
 * <p>
 * {@link range} 和 {@link phaseRangeBoost} 的单位与 {@link RegenProjector#range} 一致。
 *
 * @author Momiji142857 (with DeepSeek)
 * @since 2026-12-30
 */
public class SquareOverdriveProjector extends OverdriveProjector{
    public int range = 20;
    public int phaseRangeBoost = 5;

    public SquareOverdriveProjector(String name){
        super(name);
    }

    @Override
    public void drawPlace(int x, int y, int rotation, boolean valid){
        drawPotentialLinks(x, y);

        float wx = x * tilesize + offset, wy = y * tilesize + offset, r = range * tilesize;
        drawOverlay(wx, wy, rotation);
        Drawf.dashSquare(baseColor, wx, wy, r);
        indexer.eachBlock(player.team(), Tmp.r1.setCentered(wx, wy, r), other -> other.block.canOverdrive, other -> Drawf.selected(other, Tmp.c1.set(baseColor).a(Mathf.absin(4f, 1f))));
    }

    @Override
    public void setStats(){
        super.setStats();

        stats.remove(Stat.range);
        stats.add(Stat.range, range, StatUnit.blocks);

        if(hasBoost && findConsumer(f -> f instanceof ConsumeItems) instanceof ConsumeItems items){
            stats.remove(Stat.booster);
            // itemBoosters() 会将 rangeBoost 除以 tilesize, 这里要补回来
            stats.add(Stat.booster, StatValues.itemBoosters("+{0}%", stats.timePeriod, speedBoostPhase * 100f, phaseRangeBoost * tilesize, items.items));
        }
    }

    public class SquareOverdriveProjectorBuild extends OverdriveBuild implements Ranged{
        @Override
        public float range(){
            return range * tilesize;
        }

        @Override
        public void updateTile(){
            smoothEfficiency = Mathf.lerpDelta(smoothEfficiency, efficiency, 0.08f);
            heat = Mathf.lerpDelta(heat, efficiency > 0 ? 1f : 0f, 0.08f);
            charge += heat * Time.delta;

            if(hasBoost){
                phaseHeat = Mathf.lerpDelta(phaseHeat, optionalEfficiency, 0.1f);
            }

            if(charge >= reload){
                float realRange = (range + phaseHeat * phaseRangeBoost) * tilesize;

                charge = 0f;
                indexer.eachBlock(team, Tmp.r1.setCentered(x, y, realRange), other -> other.block.canOverdrive, other -> other.applyBoost(realBoost(), reload + 1f));
            }

            if(efficiency > 0){
                useProgress += delta();
            }

            if(useProgress >= useTime){
                consume();
                useProgress %= useTime;
            }
        }

        @Override
        public void drawSelect(){
            float realRange = (range + phaseHeat * phaseRangeBoost) * tilesize;

            indexer.eachBlock(team, Tmp.r1.setCentered(x, y, realRange), other -> other.block.canOverdrive, other -> Drawf.selected(other, Tmp.c1.set(baseColor).a(Mathf.absin(4f, 1f))));

            Drawf.dashSquare(baseColor, x, y, realRange);
        }
    }
}
