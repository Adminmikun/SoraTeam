package vn.soramc.sorateam.model;

public enum RecruitmentMode {
    AUTO("Tự động duyệt"),
    APPROVAL("Duyệt thủ công"),
    CLOSED("Đóng tuyển quân");

    private final String displayName;

    RecruitmentMode(String displayName) {
        this.displayName = displayName;
    }

    public String displayName() {
        return displayName;
    }

    public RecruitmentMode next() {
        return switch (this) {
            case AUTO -> APPROVAL;
            case APPROVAL -> CLOSED;
            case CLOSED -> AUTO;
        };
    }
}
