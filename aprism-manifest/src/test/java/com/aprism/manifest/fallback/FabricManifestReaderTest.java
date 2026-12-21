package com.aprism.manifest.fallback;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.Test;

import com.aprism.manifest.AprismManifest;
import com.aprism.manifest.ManifestParser;
import com.google.gson.JsonParser;

class FabricManifestReaderTest {

    @Test
    void projectsObjectFormEntrypointsAndMixinConfigObjects() throws Exception {
        String json = """
                {
                  "id": "objmod",
                  "version": "1.2.3",
                  "entrypoints": {
                    "main": [
                      "example.PlainEntrypoint",
                      { "value": "example.ObjectEntrypoint" },
                      { "adapter": "custom", "value": "example.AdapterEntrypoint" }
                    ],
                    "client": { "value": "example.ClientEntrypoint" }
                  },
                  "mixins": [
                    "objmod.mixins.json",
                    { "config": "objmod.client.mixins.json", "environment": "client" }
                  ]
                }
                """;

        AprismManifest manifest = FabricManifestReader.parse(
                JsonParser.parseString(json).getAsJsonObject());

        Map<String, java.util.List<String>> entrypoints = manifest.entrypoints();
        assertThat(entrypoints.get("main"))
                .containsExactly("example.PlainEntrypoint", "example.ObjectEntrypoint");
        assertThat(entrypoints.get("client"))
                .containsExactly("example.ClientEntrypoint");
        assertThat(manifest.mixins())
                .containsExactly("objmod.mixins.json", "objmod.client.mixins.json");
    }

    @Test
    void manifestParserJarPathAcceptsObjectEntrypoints() throws Exception {
        Path jar = Files.createTempFile("aprism-fabric-object-entrypoint", ".jar");
        try {
            try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(jar))) {
                out.putNextEntry(new ZipEntry("fabric.mod.json"));
                out.write(("""
                        {
                          "id": "jarpathmod",
                          "version": "1.0.0",
                          "entrypoints": {
                            "main": [
                              { "value": "example.MainEntry" }
                            ],
                            "client": [
                              "example.ClientEntry"
                            ]
                          }
                        }
                        """).getBytes(StandardCharsets.UTF_8));
                out.closeEntry();
            }

            AprismManifest manifest = new ManifestParser()
                    .tryParseFabricManifest(jar).orElseThrow();

            assertThat(manifest.id()).isEqualTo("jarpathmod");
            assertThat(manifest.entrypoints().get("main"))
                    .containsExactly("example.MainEntry");
            assertThat(manifest.entrypoints().get("client"))
                    .containsExactly("example.ClientEntry");
        } finally {
            Files.deleteIfExists(jar);
        }
    }
}
