package com.example.config;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.security.oauth2.jwt.NimbusReactiveJwtDecoder;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.web.cors.reactive.CorsConfigurationSource;

@Configuration
@EnableWebFluxSecurity
public class ManagerSecurityConfig {
    private final Set<String> allowedManagerEmails;
    private final RSAKey rsaKey;

    public ManagerSecurityConfig(
            @Value("${security.manager-emails:ricardoyalico26@gmail.com,rominagamarra615@gmail.com,ricardo27@gmail.com}") String managerEmails) {
        this.allowedManagerEmails = Arrays.stream(managerEmails.split(","))
                .map(String::trim)
                .map(email -> email.toLowerCase(Locale.ROOT))
                .filter(email -> !email.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
        this.rsaKey = generateRsaKey();
    }

    @Bean
    public SecurityWebFilterChain securityWebFilterChain(
            ServerHttpSecurity http,
            CorsConfigurationSource corsConfigurationSource,
            ReactiveJwtDecoder jwtDecoder) {
        return http
                .cors(cors -> cors.configurationSource(corsConfigurationSource))
                .csrf(ServerHttpSecurity.CsrfSpec::disable)
                .authorizeExchange(exchanges -> exchanges
                        .pathMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                        .pathMatchers(
                                "/auth/login", "/api/auth/login",
                                "/auth/token", "/api/auth/token",
                                "/auth/google", "/api/auth/google",
                                "/auth/guest/register", "/api/auth/guest/register",
                                "/auth/guest/login", "/api/auth/guest/login",
                                "/auth/guest/google", "/api/auth/guest/google",
                                "/auth/logout", "/api/auth/logout",
                                "/auth/jwks", "/api/auth/jwks"
                        ).permitAll()
                        .pathMatchers(
                                "/auth/manager/**", "/api/auth/manager/**",
                                "/manager/**", "/api/manager/**",
                                "/admin/**", "/api/admin/**"
                        )
                        .access((authentication, context) -> authentication
                                .filter(JwtAuthenticationToken.class::isInstance)
                                .cast(JwtAuthenticationToken.class)
                                .map(token -> new AuthorizationDecision(isAllowedManager(token.getToken())))
                                .defaultIfEmpty(new AuthorizationDecision(false)))
                        .pathMatchers("/auth/**", "/api/auth/**").authenticated()
                        .anyExchange().permitAll())
                .oauth2ResourceServer(oauth2 -> oauth2.jwt(jwt -> jwt.jwtDecoder(jwtDecoder)))
                .build();
    }

    @Bean
    public JWKSet jwkSet() {
        return new JWKSet(rsaKey);
    }

    @Bean
    public JwtEncoder jwtEncoder(JWKSet jwkSet) {
        return new NimbusJwtEncoder(new ImmutableJWKSet<>(jwkSet));
    }

    @Bean
    public ReactiveJwtDecoder jwtDecoder() {
        try {
            RSAPublicKey publicKey = rsaKey.toRSAPublicKey();
            NimbusReactiveJwtDecoder decoder = NimbusReactiveJwtDecoder.withPublicKey(publicKey).build();
            decoder.setJwtValidator(JwtValidators.createDefault());
            return decoder;
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to initialize RSA JWT decoder", ex);
        }
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    private static RSAKey generateRsaKey() {
        try {
            KeyPairGenerator keyPairGenerator = KeyPairGenerator.getInstance("RSA");
            keyPairGenerator.initialize(2048);
            KeyPair keyPair = keyPairGenerator.generateKeyPair();
            return new RSAKey.Builder((RSAPublicKey) keyPair.getPublic())
                    .privateKey((RSAPrivateKey) keyPair.getPrivate())
                    .keyID(UUID.randomUUID().toString())
                    .build();
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to generate RSA key pair", ex);
        }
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
