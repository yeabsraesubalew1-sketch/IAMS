package et.edu.dbu.iams.contracts;

public record VersionOnlyActionRequest(long expectedVersion, String note) {
    public VersionOnlyActionRequest(long expectedVersion) {
        this(expectedVersion, null);
    }
}
