package org.uygar.postit.data.properties;

import org.uygar.postit.system.AppPaths;

import java.io.*;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Stream;

public class PostManagerProperties {

    Properties properties;
    String propPath;

    public PostManagerProperties(String propPath) {
        this.propPath = propPath;
        properties = new Properties();
        loadProperties();
    }

    public PostManagerProperties() {
        this.propPath = "/org/uygar/application.properties";
        properties = new Properties();
        loadProperties();
    }

    public Object putProperty(String key, Object value) {
        return properties.put(key, value);
    }

    public Map<String, LocalDateTime> getAllSpecificFolders() {
        Map<String, LocalDateTime> specific = new HashMap<>();

        Iterator<Object> keysIterator = this.properties.keys().asIterator();
        while (keysIterator.hasNext()) {
            String folder = (String) keysIterator.next();
            if (folder.contains("folder_")) {
                specific.put(
                        folder.substring("folder_".length()),
                        LocalDateTime.parse(properties.getProperty(folder))
                );
            }
        }

        return specific;
    }

    public void putSpecificFolderProperty(String path) {
        String folderName = "folder_" + path;
        try {
            properties.put(folderName, LocalDateTime.now().toString());
        } catch (Exception exception) {
            this.putProperty(folderName, "1");
        }
    }

    private String getNumOfVisitedFolder(String path) {
        return (String) this.properties.get("folder_" + path);
    }

    public String getStringProperty(String propertyName) {
        return (String) this.properties.get(propertyName);
    }

    public Optional<Double> getDoubleProperty(String key) {
        try {
            return Optional.of(Double.parseDouble
                    (this.properties.getProperty(key)));
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    public Double getDoublePropertyOr(String key, double orValue) {
        return getDoubleProperty(key).orElse(orValue);
    }

    public Object getProperty(String propertyName) {
        return this.properties.get(propertyName);
    }

    public boolean getBooleanPropertyOr(String key, boolean orValue) {
        String value = properties.getProperty(key);
        return value == null ? orValue : Boolean.parseBoolean(value);
    }

    public int getIntPropertyOr(String key, int orValue) {
        try {
            return Integer.parseInt(properties.getProperty(key));
        } catch (Exception e) {
            return orValue;
        }
    }

    /**
     * Where the properties are persisted: a writable file in the user
     * configuration folder (the bundled resource is only used as default).
     */
    private Path userFile() {
        return AppPaths.propertiesFile(Paths.get(propPath).getFileName().toString());
    }

    public synchronized void storeProperties() {
        try (OutputStream outputStream = Files.newOutputStream(userFile())) {
            properties.store(outputStream, "changed properties: " + LocalDateTime.now());
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    public synchronized void loadProperties() {
        Path userFile = userFile();
        try (InputStream inputStream = Files.exists(userFile) ?
                Files.newInputStream(userFile) : PostManagerProperties.class.getResourceAsStream(propPath)) {
            if (inputStream != null) properties.load(inputStream);
        } catch (IOException e) {
            System.err.println("Impossibile leggere " + userFile + ": " + e.getMessage());
        }
    }

}
