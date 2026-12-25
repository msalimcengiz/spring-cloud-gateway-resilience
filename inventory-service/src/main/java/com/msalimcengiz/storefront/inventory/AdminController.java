package com.msalimcengiz.storefront.inventory;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Test controls. Reachable only inside the compose network; a real service would not have them. */
@RestController
@RequestMapping("/admin")
class AdminController {

    private final Faults faults;

    AdminController(Faults faults) {
        this.faults = faults;
    }

    @PostMapping("/faults")
    Faults.Settings set(@RequestBody(required = false) Faults.Settings settings) {
        faults.set(settings);
        return faults.settings();
    }

    @GetMapping("/stats")
    Faults.Stats stats() {
        return faults.stats();
    }

    @PostMapping("/reset")
    void reset() {
        faults.reset();
    }
}
