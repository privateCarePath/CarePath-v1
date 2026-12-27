package com.carepath.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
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

    private static boolean isKnown(String name, Map<String, JsonNode> known) {
        JsonNode setting = known.get(name);
        if (setting != null) {
            return !setting.has("deprecation") && !setting.path("deprecated").asBoolean(false);
        }
        // A map takes any name below it: logging.level.org.hibernate.
        for (int dot = name.lastIndexOf('.'); dot > 0; dot = name.lastIndexOf('.', dot - 1)) {
            JsonNode parent = known.get(name.substring(0, dot));
            if (parent != null) {
                return parent.path("type").asString("").startsWith("java.util.Map");
            }
        }
        return false;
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
