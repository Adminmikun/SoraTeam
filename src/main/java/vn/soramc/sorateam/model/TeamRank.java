package vn.soramc.sorateam.model;

public enum TeamRank {
    DEFAULT(0, "Thành Viên"),
    ADMIN(1, "Phó Bang"),
    OWNER(2, "Chủ Bang");

    private final int weight;
    private final String displayName;

    TeamRank(int weight, String displayName) {
        this.weight = weight;
        this.displayName = displayName;
    }

    public int weight() {
        return weight;
    }

    public String displayName() {
        return displayName;
    }

    public boolean isAtLeast(TeamRank other) {
        return this.weight >= other.weight;
    }

    public boolean outranks(TeamRank other) {
        return this.weight > other.weight;
    }
}
