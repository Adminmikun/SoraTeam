package vn.soramc.sorateam.model;

public class TeamQuest {
    public enum QuestType {
        BUILD_BLOCKS("Đặt block xây dựng"),
        HARVEST_CROPS("Thu hoạch nông sản chín"),
        BREED_ANIMALS("Nhân giống vật nuôi"),
        CATCH_FISH("Câu cá"),
        CONTRIBUTE_MONEY("Đóng góp Quỹ Bang"),
        PLAY_WAR("Tham gia trận /teamchien");

        private final String displayName;
        QuestType(String displayName) { this.displayName = displayName; }
        public String displayName() { return displayName; }
    }

    private final String id;
    private final boolean weekly;
    private final QuestType type;
    private final long target;
    private volatile long progress;
    private final double rewardMoney;
    private final long rewardScore;
    private volatile boolean completed;
    private final String periodKey; // YYYY-MM-DD hoặc YYYY-Www theo UTC+7

    public TeamQuest(String id, boolean weekly, QuestType type, long target, long progress,
                     double rewardMoney, long rewardScore, boolean completed, String periodKey) {
        this.id = id;
        this.weekly = weekly;
        this.type = type;
        this.target = target;
        this.progress = progress;
        this.rewardMoney = rewardMoney;
        this.rewardScore = rewardScore;
        this.completed = completed;
        this.periodKey = periodKey;
    }

    public String getId() { return id; }
    public boolean isWeekly() { return weekly; }
    public QuestType getType() { return type; }
    public long getTarget() { return target; }
    public long getProgress() { return progress; }
    public double getRewardMoney() { return rewardMoney; }
    public long getRewardScore() { return rewardScore; }
    public boolean isCompleted() { return completed; }
    public String getPeriodKey() { return periodKey; }

    public synchronized boolean addProgress(long delta) {
        if (completed || delta <= 0) return false;
        progress = Math.min(target, progress + delta);
        if (progress >= target) {
            completed = true;
            return true;
        }
        return false;
    }
}
