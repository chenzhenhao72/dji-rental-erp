package com.dji.config;
import lombok.Data;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import java.util.Collections;
import java.util.List;
@Data
@Component
@ConfigurationProperties(prefix="scan")
public class ScanWorkbenchProperties {
    private boolean workbenchEnabled = false;
    /** Empty preserves entry access for every actor who passes the normal permissions. */
    private List<Long> allowedUserIds = Collections.emptyList();
    /** Explicit opt-in before migration; installed journals force protection independently. */
    private boolean journalGuardEnabled = false;
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    private volatile boolean installedJournalGuard;

    /** A startup-derived latch, intentionally not a bindable configuration property. */
    void activateInstalledJournalGuard() { installedJournalGuard = true; }

    public boolean isEnabledFor(Long actorId) {
        return workbenchEnabled && (allowedUserIds == null || allowedUserIds.isEmpty()
                || allowedUserIds.contains(actorId));
    }

    public boolean guardEnabled() {
        return installedJournalGuard || workbenchEnabled || journalGuardEnabled;
    }
}
