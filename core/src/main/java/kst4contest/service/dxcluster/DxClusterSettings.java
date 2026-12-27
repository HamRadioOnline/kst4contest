package kst4contest.service.dxcluster;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** Immutable settings snapshot, suitable for a settings draft and a running connection. */
public final class DxClusterSettings {
    private final boolean enabled;
    private final boolean forwardToLoggers;
    private final boolean reconnect;
    private final String activeId;
    private final List<DxClusterProfile> profiles;

    public DxClusterSettings(boolean enabled, boolean forwardToLoggers, boolean reconnect,
                             String activeId, List<DxClusterProfile> profiles) {
        this.enabled = enabled;
        this.forwardToLoggers = forwardToLoggers;
        this.reconnect = reconnect;
        this.activeId = activeId == null ? "" : activeId;
        this.profiles = List.copyOf(profiles);
        Set<String> ids = new HashSet<>();
        for (DxClusterProfile profile : this.profiles) {
            if (!ids.add(profile.getId())) throw new IllegalArgumentException("Duplicate cluster profile id");
        }
    }

    public static DxClusterSettings defaults() {
        return new DxClusterSettings(false, true, true, "", List.of());
    }

    public boolean isEnabled() { return enabled; }
    public boolean isForwardToLoggers() { return forwardToLoggers; }
    public boolean isReconnect() { return reconnect; }
    public String getActiveId() { return activeId; }
    public List<DxClusterProfile> getProfiles() { return profiles; }
    public DxClusterProfile getActiveProfile() {
        return profiles.stream().filter(p -> p.getId().equals(activeId)).findFirst().orElse(null);
    }

    @Override public boolean equals(Object other) {
        if (!(other instanceof DxClusterSettings s)) return false;
        return enabled == s.enabled && forwardToLoggers == s.forwardToLoggers
                && reconnect == s.reconnect && activeId.equals(s.activeId) && profiles.equals(s.profiles);
    }

    @Override public int hashCode() {
        return Objects.hash(enabled, forwardToLoggers, reconnect, activeId, profiles);
    }
}
