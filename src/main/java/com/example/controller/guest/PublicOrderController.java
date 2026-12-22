package com.example.controller.guest;

import com.example.dto.guest.request.order.GuestQuoteOrderRequest;
import com.example.dto.guest.response.order.GuestOrderResponseFull;
import com.example.dto.guest.response.order.GuestQuoteOrderResponse;
import com.example.service.guest.order.GuestOrderRestFullService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;

import java.util.List;

@RestController
@RequestMapping("/guest/orders")
@RequiredArgsConstructor
public class PublicOrderController {

    @Autowired
    private GuestOrderRestFullService orderRestFullService;

    @GetMapping("/my-orders")
    public Mono<List<GuestOrderResponseFull>> getMyOrders(Authentication authentication) {
        if (!(authentication instanceof JwtAuthenticationToken jwt) || !jwt.isAuthenticated()) {
            return Mono.error(new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Debes iniciar sesión para ver tus pedidos."));
        }
        String username = jwt.getToken().getSubject();
        String email = jwt.getToken().getClaimAsString("email");
        return orderRestFullService.getOrdersForGuestAccount(username, email);
    }

    @GetMapping("/full/{id}")
    public Mono<GuestOrderResponseFull> getOrderByIdFull(@PathVariable Long id) {
        return orderRestFullService.getOrderByIdFull(id);
    }

    @GetMapping("/by-token/{token}")
    public Mono<GuestOrderResponseFull> getOrderByToken(@PathVariable String token) {
        return orderRestFullService.getOrderByToken(token);
    }

    @PostMapping("/quote")
    public Mono<GuestQuoteOrderResponse> createQuoteOrder(
            @RequestBody GuestQuoteOrderRequest request,
            Authentication authentication
    ) {
        String username = null;
        String email = null;
        if (authentication instanceof JwtAuthenticationToken jwt && jwt.isAuthenticated()) {
            username = jwt.getToken().getSubject();
            email = jwt.getToken().getClaimAsString("email");
        }
        return orderRestFullService.createQuoteOrder(request, username, email);
    }
}
