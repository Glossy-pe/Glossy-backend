package com.example.config;

import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusReactiveJwtDecoder;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.web.cors.reactive.CorsConfigurationSource;

@Configuration
@EnableWebFluxSecurity
public class ManagerSecurityConfig {
    private final Set<String> allowedManagerEmails;
    private final String jwkSetUri;

    public ManagerSecurityConfig(
            @Value("${security.manager-emails:ricardoyalico26@gmail.com,rominagamarra615@gmail.com,ricardo27@gmail.com}") String managerEmails,
            @Value("${security.jwt.jwk-set-uri:http://localhost:9000/oauth2/jwks}") String jwkSetUri) {
        this.allowedManagerEmails = Arrays.stream(managerEmails.split(","))
                .map(String::trim)
                .map(email -> email.toLowerCase(Locale.ROOT))
                .filter(email -> !email.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
        this.jwkSetUri = jwkSetUri;
    }

    @Bean
    public SecurityWebFilterChain securityWebFilterChain(
            ServerHttpSecurity http,
            CorsConfigurationSource corsConfigurationSource) {
        return http
                .cors(cors -> cors.configurationSource(corsConfigurationSource))
                .csrf(ServerHttpSecurity.CsrfSpec::disable)
                .authorizeExchange(exchanges -> exchanges
                        .pathMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                        .pathMatchers("/manager/**", "/api/manager/**", "/admin/**", "/api/admin/**")
                        .access((authentication, context) -> authentication
                                .filter(JwtAuthenticationToken.class::isInstance)
                                .cast(JwtAuthenticationToken.class)
                                .map(token -> new AuthorizationDecision(isAllowedManager(token.getToken())))
                                .defaultIfEmpty(new AuthorizationDecision(false)))
                        .anyExchange().permitAll())
                .oauth2ResourceServer(oauth2 -> oauth2.jwt(jwt -> jwt.jwtDecoder(jwtDecoder())))
                .build();
    }

    @Bean
    public ReactiveJwtDecoder jwtDecoder() {
        NimbusReactiveJwtDecoder decoder = NimbusReactiveJwtDecoder.withJwkSetUri(jwkSetUri).build();
        decoder.setJwtValidator(JwtValidators.createDefault());
        return decoder;
    }

    private boolean isAllowedManager(Jwt jwt) {
        String email = jwt.getClaimAsString("email");
        if (email == null || !allowedManagerEmails.contains(email.trim().toLowerCase(Locale.ROOT))) {
            return false;
        }

        String scope = jwt.getClaimAsString("scope");
        return scope != null && (scope.contains("ROLE_MANAGER") || scope.contains("ROLE_USER"));
    }
}
