package me.cortex.voxy.commonImpl;

public interface IWorldGetIdentifier {
    WorldIdentifier voxy$getIdentifier();

    /**
     * Replaces the level's identifier. null means "not known yet": Voxy then neither ingests nor renders the level
     * (used while a multiplayer world's fingerprint is being collected, see MultiplayerWorldFingerprint).
     */
    void voxy$setIdentifier(WorldIdentifier identifier);
}
