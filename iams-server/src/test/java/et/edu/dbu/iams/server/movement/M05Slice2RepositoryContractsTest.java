package et.edu.dbu.iams.server.movement;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Slice 2 contract checks ensuring M05 repositories expose zero generic row mutators,
 * zero delete operations, and only whitelisted transition methods on {@link AssetTransferRepository}.
 */
class M05Slice2RepositoryContractsTest {

    @Test
    void assetTransferRepositoryExposesOnlyWhitelistedTransitionUpdatesAndZeroDeletes() {
        Set<String> methodNames = Arrays.stream(AssetTransferRepository.class.getDeclaredMethods())
                .map(Method::getName)
                .collect(Collectors.toSet());

        Set<String> expectedTransitions = Set.of(
                "markApproved",
                "markRejected",
                "markCancelled",
                "markDispatched",
                "markAcceptedPermanent",
                "markAcceptedTemporary",
                "markReturned",
                "markCompletedReturn",
                "markConversionRequested",
                "markConversionRejected",
                "markConvertedPermanent"
        );
        assertTrue(methodNames.containsAll(expectedTransitions));

        for (String name : methodNames) {
            assertFalse(name.toLowerCase().contains("delete"), "No delete methods allowed: " + name);
            assertFalse(name.equals("update") || name.equals("updateRow") || name.equals("save"),
                    "No generic update method allowed: " + name);
            if (name.startsWith("mark")) {
                assertTrue(expectedTransitions.contains(name), "Unexpected transition mutator: " + name);
            }
        }
    }

    @Test
    void insertOnlyAndSequenceRepositoriesExposeZeroDisallowedMutators() {
        for (Class<?> appendOnlyRepo : Set.of(BulkAllocationRepository.class, MovementHistoryRepository.class)) {
            for (Method m : appendOnlyRepo.getDeclaredMethods()) {
                String lower = m.getName().toLowerCase();
                assertFalse(lower.contains("update"),
                        appendOnlyRepo.getSimpleName() + " must be insert-only: " + m.getName());
                assertFalse(lower.contains("delete"),
                        appendOnlyRepo.getSimpleName() + " must have zero delete methods: " + m.getName());
            }
        }
        Set<String> seqMethods = Arrays.stream(M05CodeSequenceRepository.class.getDeclaredMethods())
                .map(Method::getName)
                .collect(Collectors.toSet());
        assertEquals(Set.of("nextBatchCode", "nextTransferCode", "nextCode"), seqMethods);
    }
}
