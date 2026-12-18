package kst4contest.service.update;

import kst4contest.service.update.model.PackageType;

import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Determines the installation type at runtime. Deliberately conservative: a wrong
 * classification inside a sandbox does the most harm, so Flatpak is detected first and
 * anything unclear resolves to {@link PackageType#UNKNOWN}.
 */
public final class RuntimePackageTypeResolver {

    static final String PACKAGE_TYPE_PROPERTY = "kst4contest.packageType";
    private static final Path FLATPAK_INFO = Path.of("/.flatpak-info");

    private final Function<String, String> property;
    private final Function<String, String> env;
    private final Predicate<Path> exists;

    public RuntimePackageTypeResolver() {
        this(System::getProperty, System::getenv, Files::isRegularFile);
    }

    public RuntimePackageTypeResolver(Function<String, String> property,
                                      Function<String, String> env,
                                      Predicate<Path> exists) {
        this.property = property;
        this.env = env;
        this.exists = exists;
    }

    /** Resolves in order: Flatpak markers, build property, AppImage environment, else UNKNOWN. */
    public PackageType resolve() {
        if (exists.test(FLATPAK_INFO) || isSet(env.apply("FLATPAK_ID"))) {
            return PackageType.FLATPAK;
        }
        PackageType fromProperty = PackageType.fromFeedId(property.apply(PACKAGE_TYPE_PROPERTY));
        if (fromProperty == PackageType.LINUX_APPIMAGE) {
            return appImagePath().isPresent() ? PackageType.LINUX_APPIMAGE : PackageType.UNKNOWN;
        }
        if (fromProperty != PackageType.UNKNOWN) {
            return fromProperty;
        }
        return appImagePath().isPresent() ? PackageType.LINUX_APPIMAGE : PackageType.UNKNOWN;
    }

    /** The running AppImage file, if {@code APPIMAGE} points to an existing file. */
    public Optional<Path> appImagePath() {
        String value = env.apply("APPIMAGE");
        if (!isSet(value)) {
            return Optional.empty();
        }
        Path path;
        try {
            path = Path.of(value);
        } catch (InvalidPathException e) {
            return Optional.empty();
        }
        return exists.test(path) ? Optional.of(path) : Optional.empty();
    }

    private static boolean isSet(String value) {
        return value != null && !value.isBlank();
    }
}
