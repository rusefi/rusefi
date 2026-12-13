package com.opensr5.ini;

/**
 * {@code wueAnalyzeMap = wueCurveName, afrTempCompensationCurve, targetTableName, measuredChannel,
 * coolantTempChannel, wueChannel, egoCorrectionChannel, activeCondition} of the [WueAnalyze] section.
 */
public class WueAnalyzeMap {
    private final String wueCurveName;
    private final String afrTempCompensationCurve;
    private final String targetTableName;
    private final String measuredChannel;
    private final String coolantTempChannel;
    private final String wueChannel;
    private final String egoCorrectionChannel;
    private final String activeCondition;

    public WueAnalyzeMap(String wueCurveName, String afrTempCompensationCurve, String targetTableName, String measuredChannel,
                         String coolantTempChannel, String wueChannel, String egoCorrectionChannel, String activeCondition) {
        this.wueCurveName = wueCurveName;
        this.afrTempCompensationCurve = afrTempCompensationCurve;
        this.targetTableName = targetTableName;
        this.measuredChannel = measuredChannel;
        this.coolantTempChannel = coolantTempChannel;
        this.wueChannel = wueChannel;
        this.egoCorrectionChannel = egoCorrectionChannel;
        this.activeCondition = activeCondition;
    }

    public String getWueCurveName() {
        return wueCurveName;
    }

    public String getAfrTempCompensationCurve() {
        return afrTempCompensationCurve;
    }

    public String getTargetTableName() {
        return targetTableName;
    }

    public String getMeasuredChannel() {
        return measuredChannel;
    }

    public String getCoolantTempChannel() {
        return coolantTempChannel;
    }

    public String getWueChannel() {
        return wueChannel;
    }

    public String getEgoCorrectionChannel() {
        return egoCorrectionChannel;
    }

    public String getActiveCondition() {
        return activeCondition;
    }

    @Override
    public String toString() {
        return "WueAnalyzeMap{" +
                "wueCurveName='" + wueCurveName + '\'' +
                ", afrTempCompensationCurve='" + afrTempCompensationCurve + '\'' +
                ", targetTableName='" + targetTableName + '\'' +
                ", measuredChannel='" + measuredChannel + '\'' +
                ", coolantTempChannel='" + coolantTempChannel + '\'' +
                ", wueChannel='" + wueChannel + '\'' +
                ", egoCorrectionChannel='" + egoCorrectionChannel + '\'' +
                ", activeCondition='" + activeCondition + '\'' +
                '}';
    }
}
