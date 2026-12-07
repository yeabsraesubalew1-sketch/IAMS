package et.edu.dbu.iams.server.authorization;

import et.edu.dbu.iams.server.auth.AuthenticatedPrincipal;

import java.util.Locale;

/**
 * Reusable Separation of Duties (SoD) verifier comparing immutable user IDs and
 * canonical Institutional Person IDs.
 */
public final class SeparationOfDuties {

    private SeparationOfDuties() {
    }

    public static boolean isSelfTarget(AuthenticatedPrincipal principal, long targetUserId) {
        return principal != null && principal.userId() == targetUserId;
    }

    public static boolean conflictsWithAnyActor(
            AuthenticatedPrincipal principal,
            SeparationOfDutiesContext context
    ) {
        if (principal == null || context == null) {
            return false;
        }
        if (context.forbidSameUserId()
                && context.targetUserId() != null
                && principal.userId() == context.targetUserId()) {
            return true;
        }
        if (context.conflictingUserIds().contains(principal.userId())) {
            return true;
        }
        String actorPerson = principal.institutionalPersonIdCanonical();
        for (String conflictingPerson : context.conflictingCanonicalPersonIds()) {
            if (conflictingPerson != null
                    && conflictingPerson.trim().toUpperCase(Locale.ROOT).equals(actorPerson)) {
                return true;
            }
        }
        return false;
    }
}
