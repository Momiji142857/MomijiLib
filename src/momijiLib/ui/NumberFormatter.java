package momijiLib.ui;

import arc.math.Mathf;
import arc.util.Strings;
import mindustry.core.UI;

/**
 * 库内共用的数字格式化工具.
 * <p>
 * 合并原 OmniCrafter.fmtNum / longFmtNum 与 MultiCrafter.powerFmtNum, 统一产出带颜色标记的文本.
 * 三段实现分别按各自原有阈值保留, 不改变显示结果.
 *
 * @author Momiji142857 (with DeepSeek)
 * @since 2026-12-17
 */
public final class NumberFormatter{
    private NumberFormatter(){
    }

    /** 通用数字格式化: 支持特殊值、千/百万/十亿单位与科学计数法. */
    public static String fmtNum(float number){
        if(Float.isInfinite(number)) return number > 0 ? "∞" : "-∞";
        if(Float.isNaN(number)) return "NaN";
        if(number == 0f) return "0";

        String sign = number < 0 ? "-" : "";
        float abs = Math.abs(number);

        if(abs >= 1_000_000_000f){
            return sign + Strings.autoFixed(abs / 1_000_000_000f, 2) + "[gray]" + UI.billions + "[]";
        }else if(abs >= 1_000_000f){
            return sign + Strings.autoFixed(abs / 1_000_000f, 2) + "[gray]" + UI.millions + "[]";
        }else if(abs >= 100_000f){
            return sign + Strings.autoFixed(abs / 1000f, 0) + "[gray]" + UI.thousands + "[]";
        }else if(abs >= 10_000f){
            return sign + Strings.autoFixed(abs / 1000f, 1) + "[gray]" + UI.thousands + "[]";
        }else if(abs >= 1000f){
            return sign + Strings.autoFixed(abs / 1000f, 2) + "[gray]" + UI.thousands + "[]";
        }

        if(abs >= 100f){
            return sign + Strings.fixed(abs, 0);
        }else if(abs >= 10f){
            return sign + Strings.fixed(abs, 1);
        }else if(abs >= 0.01f){
            return sign + Strings.fixed(abs, 2);
        }

        if(abs < 0.000_001f) return "0.00";
        return scientific(abs, abs, sign, "[gray]");
    }

    /** 生命/电量等大数字格式化: 阈值与原 OmniCrafter.longFmtNum 一致. */
    public static String longFmtNum(float number){
        if(Float.isInfinite(number)) return number > 0 ? "∞" : "-∞";
        if(Float.isNaN(number)) return "NaN";
        if(number == 0f) return "0";

        String sign = number < 0 ? "-" : "";
        float abs = Math.abs(number);

        if(abs >= 100_000_000f){
            return sign + Strings.autoFixed(abs / 1_000_000f, 2) + "[gray]" + UI.millions + "[]";
        }else if(abs >= 1_000_000f){
            return sign + Strings.autoFixed(abs / 1000f, 1) + "[gray]" + UI.thousands + "[]";
        }else if(abs >= 100_000f){
            return sign + Strings.autoFixed(abs / 1000f, 2) + "[gray]" + UI.thousands + "[]";
        }

        if(abs >= 0.01f){
            return sign + Strings.autoFixed(abs, 2);
        }

        if(abs < 0.000_001f) return "0.00";
        return scientific(abs, abs, sign, "[gray]");
    }

    /** 电力数值格式化: 阈值与原 MultiCrafter.powerFmtNum 一致. */
    public static String powerFmtNum(float value){
        float abs = Math.abs(value);
        if(abs >= 1_000_000f) return UI.formatAmount((long) value);
        if(abs >= 0.01f) return Strings.autoFixed(value, 2);
        if(abs == 0f) return "0";
        if(abs < 0.000_001f) return "0";
        return scientific(value, abs, "", "[lightgray]");
    }

    /** 三种格式化共用的科学计数法尾部; 由调用方保留各自原来的阈值与符号处理方式. */
    private static String scientific(float value, float abs, String sign, String color){
        int exponent = (int) Math.floor(Math.log10(abs));
        float mantissa = (float) (value / Math.pow(10, exponent));
        mantissa = Mathf.round(mantissa, 2);
        return sign + mantissa + color + "E" + exponent + "[]";
    }
}
