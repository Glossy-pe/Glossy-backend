package com.example.controller.guest;

import com.example.dto.manager.request.presence.PresencePingRequest;
import com.example.service.manager.presence.PresenceService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/presence")
@RequiredArgsConstructor
public class PresenceController {

    private final PresenceService presenceService;

    @PostMapping("/ping")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public Mono<Void> ping(@RequestBody PresencePingRequest request,
                           @RequestHeader(value = "User-Agent", required = false) String userAgent) {
        if (!isBot(userAgent)) {
            presenceService.ping(request.visitorId(), request.path());
        }
        return Mono.empty();
    }

    @PostMapping("/leave")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public Mono<Void> leave(@RequestBody PresencePingRequest request) {
        presenceService.leave(request.visitorId());
        return Mono.empty();
    }

    private boolean isBot(String ua) {
        if (ua == null) return true;
        String s = ua.toLowerCase();
        return s.contains("bot") || s.contains("crawler") || s.contains("spider") || s.contains("headless");
    }
}