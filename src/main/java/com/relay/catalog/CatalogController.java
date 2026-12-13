package com.relay.catalog;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** The node and trigger types a definition may use, with their params: what builders render forms from. */
@RestController
class CatalogController {

    private final NodeCatalog catalog;

    CatalogController(NodeCatalog catalog) {
        this.catalog = catalog;
    }

    @GetMapping("/catalog")
    NodeCatalog catalog() {
        return catalog;
    }
}
