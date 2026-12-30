package com.carepath.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.boot.context.properties.source.ConfigurationPropertyName;
import org.springframework.boot.context.properties.source.ConfigurationPropertySource;
import org.springframework.boot.context.properties.source.ConfigurationPropertyState;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Spring Boot ignores a setting whose name it doesn't know, or no longer knows, without a word. An update may
 * rename one, and then what the setting guards against is back. So every name in the files must be a current one.
 */
class SettingsAreKnownTest {

    private static final List<String> FILES = List.of("application.yml", "application-dev.yml", "application-prod.yml");
    private static final Pattern LIBRARY = Pattern.compile("(spring|server|management|logging)\\..*");
    private static final Pattern CONTAINER = Pattern.compile("(?m)^\\s+((?:SPRING|SERVER|MANAGEMENT|LOGGING)_[A-Z0-9_]+):");

    @Test
    void everySettingInTheFiles_isOneTheLibrariesKnow() throws IOException {
        Map<String, JsonNode> known = knownSettings();
        assertThat(known).containsKeys("spring.datasource.url", "server.port");

        List<String> wrong = new ArrayList<>();
        for (String file : FILES) {
            YamlPropertiesFactoryBean yaml = new YamlPropertiesFactoryBean();
            yaml.setResources(new ClassPathResource(file));
            for (String name : yaml.getObject().stringPropertyNames()) {
                if (LIBRARY.matcher(name).matches() && !isKnown(name.replaceAll("\\[\\d+]", ""), known)) {
                    wrong.add(file + ": " + name);
                }
            }
        }
        assertThat(wrong).as("settings that Spring Boot ignores or is about to drop").isEmpty();
    }

    /** The same for what the containers give as environment variables. Spring itself says which setting each one is. */
    @Test
    void everySettingOfTheContainers_isOneTheLibrariesKnow() throws IOException {
        Set<String> given = new TreeSet<>();
        try (Stream<Path> files = Files.walk(Path.of("deploy"))) {
            for (Path file : files.filter(path -> path.getFileName().toString().matches("docker-compose.*\\.yml")).toList()) {
                CONTAINER.matcher(Files.readString(file)).results().forEach(found -> given.add(found.group(1)));
            }
        }
        // One that our own files read by name is ours, whatever it begins with.
        for (String file : FILES) {
            String text = new ClassPathResource(file).getContentAsString(StandardCharsets.UTF_8);
            given.removeIf(name -> text.contains("${" + name));
        }
        assertThat(given).contains("SPRING_FLYWAY_USER", "SERVER_TOMCAT_REMOTEIP_INTERNAL_PROXIES");

        Map<String, JsonNode> known = knownSettings();
        assertThat(given).as("settings that Spring Boot ignores or is about to drop")
                .allMatch(variable -> isKnownVariable(variable, known));
    }

    @Test
    void aVariableMayNameAnythingBelowAMap_butNothingMisspelt() throws IOException {
        Map<String, JsonNode> known = knownSettings();

        assertThat(List.of("LOGGING_LEVEL_ROOT", "LOGGING_LEVEL_ORG_HIBERNATE", "SERVER_PORT"))
                .allMatch(variable -> isKnownVariable(variable, known));
        assertThat(List.of("LOGGING_LEVLE_ROOT", "SPRING_FLYWAY_PASSWROD", "SERVER_PORT_X"))
                .noneMatch(variable -> isKnownVariable(variable, known));
    }

    private static boolean isKnownVariable(String variable, Map<String, JsonNode> known) {
        ConfigurationPropertySource source = ConfigurationPropertySource.from(new SystemEnvironmentPropertySource(
                StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, Map.of(variable, "x")));
        return known.keySet().stream().filter(name -> isKnown(name, known)).anyMatch(name -> {
            ConfigurationPropertyName setting = ConfigurationPropertyName.ofIfValid(name);
            return setting != null && (source.getConfigurationProperty(setting) != null || isMap(known.get(name))
                    && source.containsDescendantOf(setting) == ConfigurationPropertyState.PRESENT);
        });
    }

    private static boolean isKnown(String name, Map<String, JsonNode> known) {
        JsonNode setting = known.get(name);
        if (setting != null) {
            return !setting.has("deprecation") && !setting.path("deprecated").asBoolean(false);
        }
        // A map takes any name below it: logging.level.org.hibernate.
        for (int dot = name.lastIndexOf('.'); dot > 0; dot = name.lastIndexOf('.', dot - 1)) {
            JsonNode parent = known.get(name.substring(0, dot));
            if (parent != null) {
                return isMap(parent);
            }
        }
        return false;
    }

    private static boolean isMap(JsonNode setting) {
        return setting.path("type").asString("").startsWith("java.util.Map");
    }

    private static Map<String, JsonNode> knownSettings() throws IOException {
        Map<String, JsonNode> known = new TreeMap<>();
        for (URL file : Collections.list(SettingsAreKnownTest.class.getClassLoader()
                .getResources("META-INF/spring-configuration-metadata.json"))) {
            try (InputStream in = file.openStream()) {
                for (JsonNode setting : new JsonMapper().readTree(in).path("properties")) {
                    known.put(setting.path("name").asString(), setting);
                }
            }
        }
        return known;
    }
}
