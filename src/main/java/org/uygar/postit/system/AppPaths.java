package org.uygar.postit.system;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * Resolves where Post Manager keeps its data, following the conventions
 * of the host operating system:
 *  - Linux:   $XDG_DATA_HOME/post-manager, $XDG_CONFIG_HOME/post-manager
 *  - macOS:   ~/Library/Application Support/Post Manager
 *  - Windows: %APPDATA%\Post Manager
 */
public final class AppPaths {

    public static final String APP_ID = "post-manager";
    public static final String APP_NAME = "Post Manager";

    private AppPaths() {
    }

    public enum OS {LINUX, MAC, WINDOWS, OTHER}

    public static OS os() {
        String name = System.getProperty("os.name", "").toLowerCase();
        if (name.contains("win")) return OS.WINDOWS;
        if (name.contains("mac")) return OS.MAC;
        if (name.contains("nux") || name.contains("nix")) return OS.LINUX;
        return OS.OTHER;
    }

    private static Path home() {
        return Paths.get(System.getProperty("user.home"));
    }

    private static Path fromEnvOr(String env, Path fallback) {
        String value = System.getenv(env);
        return value == null || value.isBlank() ? fallback : Paths.get(value);
    }

    public static Path dataDir() {
        switch (os()) {
            case WINDOWS:
                return ensure(fromEnvOr("APPDATA", home().resolve("AppData").resolve("Roaming")).resolve(APP_NAME));
            case MAC:
                return ensure(home().resolve("Library").resolve("Application Support").resolve(APP_NAME));
            default:
                return ensure(fromEnvOr("XDG_DATA_HOME", home().resolve(".local").resolve("share")).resolve(APP_ID));
        }
    }

    public static Path configDir() {
        if (os() == OS.LINUX || os() == OS.OTHER)
            return ensure(fromEnvOr("XDG_CONFIG_HOME", home().resolve(".config")).resolve(APP_ID));
        return dataDir();
    }

    public static Path databaseFile() {
        return dataDir().resolve("post.db");
    }

    public static Path propertiesFile(String fileName) {
        return configDir().resolve(fileName);
    }

    public static Path iconFile() {
        return dataDir().resolve("icon.png");
    }

    private static Path ensure(Path dir) {
        try {
            Files.createDirectories(dir);
        } catch (IOException e) {
            e.printStackTrace();
        }
        return dir;
    }

}
