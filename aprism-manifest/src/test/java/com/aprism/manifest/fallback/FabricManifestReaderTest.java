package com.aprism.manifest.fallback;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.junit.jupiter.api.Test;

import com.aprism.manifest.AprismManifest;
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
}