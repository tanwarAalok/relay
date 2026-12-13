package com.relay.catalog;

import java.nio.file.Path;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.json.JsonMapper;

@Configuration(proxyBeanMethods = false)
class CatalogConfig {

    @Bean
    NodeCatalog nodeCatalog(JsonMapper jsonMapper, @Value("${relay.catalog-file}") Path catalogFile) {
        return NodeCatalog.load(jsonMapper, catalogFile);
    }
}
