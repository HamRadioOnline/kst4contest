package kst4contest.service.update;

import kst4contest.service.update.model.PackageType;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;

class RuntimePackageTypeResolverTest {

    private static final String PROP = "kst4contest.packageType";

    private static RuntimePackageTypeResolver resolver(Map<String, String> props,
                                                       Map<String, String> env,
                                                       Set<String> existing) {
        Predicate<Path> exists = p -> existing.contains(p.toString());
        return new RuntimePackageTypeResolver(props::get, env::get, exists);
    }

    @Test
    void flatpakInfoBeatsProperty() {
        var r = resolver(Map.of(PROP, "windows-msi"), Map.of(), Set.of("/.flatpak-info"));
        assertEquals(PackageType.FLATPAK, r.resolve());
    }

    @Test
    void flatpakIdEnv() {
        var r = resolver(Map.of(PROP, "linux-deb"), Map.of("FLATPAK_ID", "io.example.App"), Set.of());
        assertEquals(PackageType.FLATPAK, r.resolve());
    }

    @Test
    void propertyWins() {
        var r = resolver(Map.of(PROP, "windows-msi"), Map.of(), Set.of());
        assertEquals(PackageType.WINDOWS_MSI, r.resolve());
    }

    @Test
    void unknownPropertyIsUnknown() {
        var r = resolver(Map.of(PROP, "bogus"), Map.of(), Set.of());
        assertEquals(PackageType.UNKNOWN, r.resolve());
    }

    @Test
    void appImagePropertyWithoutEnvIsUnknown() {
        var r = resolver(Map.of(PROP, "linux-appimage"), Map.of(), Set.of());
        assertEquals(PackageType.UNKNOWN, r.resolve());
        assertTrue(r.appImagePath().isEmpty());
    }

    @Test
    void appImagePropertyWithMissingFileIsUnknown() {
        var r = resolver(Map.of(PROP, "linux-appimage"), Map.of("APPIMAGE", "/opt/k.AppImage"), Set.of());
        assertEquals(PackageType.UNKNOWN, r.resolve());
        assertTrue(r.appImagePath().isEmpty());
    }

    @Test
    void appImagePropertyWithExistingFileIsAppImage() {
        var r = resolver(Map.of(PROP, "linux-appimage"), Map.of("APPIMAGE", "/opt/k.AppImage"),
                Set.of("/opt/k.AppImage"));
        assertEquals(PackageType.LINUX_APPIMAGE, r.resolve());
    }

    @Test
    void appImageEnvGivesAppImage() {
        var r = resolver(Map.of(), Map.of("APPIMAGE", "/opt/k.AppImage"), Set.of("/opt/k.AppImage"));
        assertEquals(PackageType.LINUX_APPIMAGE, r.resolve());
        assertEquals(Path.of("/opt/k.AppImage"), r.appImagePath().orElseThrow());
    }

    @Test
    void allNullNoNpe() {
        var r = resolver(Map.of(), Map.of(), Set.of());
        assertEquals(PackageType.UNKNOWN, r.resolve());
        assertFalse(r.appImagePath().isPresent());
    }

    @Test
    void invalidAppImagePathIsNoAppImage() {
        var r = resolver(Map.of(PROP, "linux-appimage"), Map.of("APPIMAGE", "/opt/bad\0name.AppImage"), Set.of());
        assertTrue(r.appImagePath().isEmpty());
        assertEquals(PackageType.UNKNOWN, r.resolve());
    }
}
