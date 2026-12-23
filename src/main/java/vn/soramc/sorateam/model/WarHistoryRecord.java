package vn.soramc.sorateam.model;

import java.util.UUID;

public record WarHistoryRecord(
        long id,
        UUID teamId,
        String opponentName,
        String rosterMode,
        int selfScore,
        int opponentScore,
        boolean won,
        int ratingDelta,
        String mvpName,
        long timestamp
) {}
