package com.example.controller.Manager;

import com.example.service.manager.shalom.ShalomService;
import com.example.service.manager.shalom.ShalomService.ShalomCookie;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/manager/shalom")
@RequiredArgsConstructor
public class ManagerShalomController {

    private final ShalomService shalomService;

    public record SaveSessionRequest(
            List<ShalomCookie> cookies,
            String rawInput
    ) {}

    @GetMapping("/session")
    public Mono<Map<String, Object>> getSessionStatus() {
        return shalomService.getSessionStatus();
    }

    @PostMapping("/session")
    public Mono<Map<String, Object>> saveSession(@RequestBody SaveSessionRequest request) {
        return shalomService.saveSession(
                request != null ? request.cookies() : null,
                request != null ? request.rawInput() : null
        );
    }

    @DeleteMapping("/session")
    public Mono<Map<String, Object>> clearSession() {
        return shalomService.clearSession();
    }

    @GetMapping("/shipments")
    public Mono<Map<String, Object>> listShipments(
            @RequestParam(name = "from_date", required = false) String fromDate,
            @RequestParam(name = "to_date", required = false) String toDate,
            @RequestParam(name = "scope", defaultValue = "all") String scope,
            @RequestParam(name = "page", defaultValue = "1") int page,
            @RequestParam(name = "order_number", required = false) String orderNumber,
            @RequestParam(name = "document_number", required = false) String documentNumber,
            @RequestParam(name = "destination", required = false) String destination
    ) {
        return shalomService.listShipments(fromDate, toDate, scope, page, orderNumber, documentNumber, destination);
    }

    @GetMapping("/shipments/pending")
    public Mono<Map<String, Object>> listPendingShipments(
            @RequestParam(name = "page", defaultValue = "1") int page
    ) {
        return shalomService.listPendingShipments(page);
    }

    @GetMapping("/shipments/{oseId}/ticket-pdf")
    public Mono<ResponseEntity<byte[]>> downloadTicketPdf(@PathVariable long oseId) {
        return shalomService.downloadTicketPdf(oseId)
                .map(result -> ResponseEntity.ok()
                        .header(
                                HttpHeaders.CONTENT_DISPOSITION,
                                ContentDisposition.attachment().filename(result.filename()).build().toString()
                        )
                        .header(HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS, HttpHeaders.CONTENT_DISPOSITION)
                        .contentType(MediaType.APPLICATION_PDF)
                        .body(result.content()));
    }

    @GetMapping("/shipments/{identifier}")
    public Mono<Map<String, Object>> getShipmentDetail(@PathVariable String identifier) {
        return shalomService.getShipmentDetail(identifier);
    }
}
