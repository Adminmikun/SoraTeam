package vn.soramc.sorateam.model;

public enum ScoreAxis {
    OVERALL("Tổng Hợp"),
    BUILDING("Xây Dựng"),
    FARMING("Chăn Nuôi"),
    ECONOMY("Kinh Tế"),
    WAR("Team Chiến");

    private final String displayName;

    ScoreAxis(String displayName) {
        this.displayName = displayName;
    }

    public String displayName() {
        return displayName;
    }
}
