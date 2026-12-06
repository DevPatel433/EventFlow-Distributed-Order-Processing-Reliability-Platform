package com.eventflow.api;

import com.eventflow.messaging.Destination;
import com.eventflow.messaging.DlqService;
import com.eventflow.messaging.StuckOrderRecovery;
import com.eventflow.worker.ChaosSettings;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Operator endpoints (ADMIN role): DLQ inspection/redrive, failure injection, manual recovery. */
@RestController
@RequestMapping("/api/v1/admin")
public class AdminController {

    private final DlqService dlq;
    private final ChaosSettings chaos;
    private final StuckOrderRecovery recovery;

    public AdminController(DlqService dlq, ChaosSettings chaos, StuckOrderRecovery recovery) {
        this.dlq = dlq;
        this.chaos = chaos;
        this.recovery = recovery;
    }

    @GetMapping("/dlq")
    public Map<Destination, Long> dlqDepths() {
        return dlq.depths();
    }

    @PostMapping("/dlq/{destination}/redrive")
    public Map<String, Integer> redrive(@PathVariable Destination destination,
                                        @RequestParam(defaultValue = "100") int max) {
        return Map.of("moved", dlq.redrive(destination, Math.min(Math.max(max, 1), 1000)));
    }

    @GetMapping("/chaos")
    public ChaosSettings.Settings getChaos() {
        return chaos.get();
    }

    /** Failure injection: declineRate and transientErrorRate in [0,1]. */
    @PutMapping("/chaos")
    public ChaosSettings.Settings setChaos(@RequestBody ChaosSettings.Settings settings) {
        if (!inRange(settings.declineRate()) || !inRange(settings.transientErrorRate())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Rates must be between 0 and 1");
        }
        chaos.set(settings);
        return settings;
    }

    @PostMapping("/recovery/run")
    public Map<String, Integer> runRecovery() {
        return Map.of("reenqueued", recovery.recoverStuckOrders());
    }

    private static boolean inRange(double v) {
        return v >= 0.0 && v <= 1.0;
    }
}
