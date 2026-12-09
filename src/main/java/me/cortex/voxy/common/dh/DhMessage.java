package me.cortex.voxy.common.dh;

public sealed interface DhMessage {
    record CloseReason(String reason) implements DhMessage {}

    record LevelInit(String dimension, String serverKey, String levelKey, long serverTimeMs) implements DhMessage {}

    record RequestLevelInit(String dimension) implements DhMessage {}

    //Both directions, the server replies with the constrained values
    record SessionConfig(int generatorPlan,
                         int maxGenerationRequestDistance,
                         int generationCenterChunkX,
                         int generationCenterChunkZ,
                         int generationMaxChunkRadius,
                         int generationRequestRateLimit,
                         boolean realTimeUpdatesEnabled,
                         int realTimeUpdateRadiusChunks,
                         boolean syncOnLoadEnabled,
                         int maxSyncOnLoadDistance,
                         int syncOnLoadRateLimit,
                         int playerBandwidthLimitKBps) implements DhMessage {
        public static final int PLAN_SURFACE_THEN_CHUNKS = 0;
        public static final int PLAN_DISABLED = 3;
    }

    record Cancel(int tracker) implements DhMessage {}

    //type: 0 rate limited, 1 out of range, 2 rejected, 3 requires splitting
    record Failure(int tracker, int type, String message) implements DhMessage {
        public static final int RATE_LIMITED = 0;
        public static final int REQUEST_OUT_OF_RANGE = 1;
        public static final int REQUEST_REJECTED = 2;
        public static final int SECTION_REQUIRES_SPLITTING = 3;
    }

    //clientTimestampMs null means a generation request, otherwise a sync request
    record FullDataSourceRequest(int tracker, String levelKey, long sectionPos, Long clientTimestampMs) implements DhMessage {}

    //hasData false means "your copy is up to date"
    record FullDataSourceResponse(int tracker, boolean hasData, int bufferId) implements DhMessage {}

    record FullDataPartialUpdate(String levelKey, int bufferId) implements DhMessage {}

    record FullDataSplit(int bufferId, byte[] data, boolean isFirst) implements DhMessage {}
}
