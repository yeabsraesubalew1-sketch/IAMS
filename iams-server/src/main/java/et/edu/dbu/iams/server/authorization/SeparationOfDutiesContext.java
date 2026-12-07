package et.edu.dbu.iams.server.authorization;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Actors that must remain distinct from the current actor under Separation of Duties (SoD).
 */
public record SeparationOfDutiesContext(
        boolean forbidSameUserId,
        Long targetUserId,
        Set<Long> conflictingUserIds,
        Set<String> conflictingCanonicalPersonIds
) {
    public SeparationOfDutiesContext {
        conflictingUserIds = conflictingUserIds == null || conflictingUserIds.isEmpty()
                ? Set.of()
                : Collections.unmodifiableSet(new LinkedHashSet<>(conflictingUserIds));
        conflictingCanonicalPersonIds = conflictingCanonicalPersonIds == null || conflictingCanonicalPersonIds.isEmpty()
                ? Set.of()
                : Collections.unmodifiableSet(new LinkedHashSet<>(conflictingCanonicalPersonIds));
    }

    public static SeparationOfDutiesContext none() {
        return new SeparationOfDutiesContext(false, null, Set.of(), Set.of());
    }

    public static SeparationOfDutiesContext forbidSelfTarget(long targetUserId) {
        return new SeparationOfDutiesContext(true, targetUserId, Set.of(targetUserId), Set.of());
    }

    public static SeparationOfDutiesContext distinctFromActors(
            Set<Long> conflictingUserIds,
            Set<String> conflictingCanonicalPersonIds
    ) {
        return new SeparationOfDutiesContext(false, null, conflictingUserIds, conflictingCanonicalPersonIds);
    }
}
