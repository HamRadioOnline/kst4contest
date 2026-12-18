package kst4contest.service.update.model;

/** One downloadable artifact announced by the {@code <updatePackages>} block of the version feed. */
public class UpdatePackageInfo {

    private final PackageType packageType;
    private final String architecture;
    private final String fileName;
    private final long fileSizeBytes;

    public UpdatePackageInfo(PackageType packageType, String architecture, String fileName, long fileSizeBytes) {
        this.packageType = packageType;
        this.architecture = architecture;
        this.fileName = fileName;
        this.fileSizeBytes = fileSizeBytes;
    }

    public PackageType packageType() {
        return packageType;
    }

    public String architecture() {
        return architecture;
    }

    public String fileName() {
        return fileName;
    }

    public long fileSizeBytes() {
        return fileSizeBytes;
    }
}
