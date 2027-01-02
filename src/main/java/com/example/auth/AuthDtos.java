package com.example.auth;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

public final class AuthDtos {
    private AuthDtos() {}

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class LoginRequest {
        private String username;
        private String password;
        private String clientId;
        private String clientSecret;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class LoginResponse {
        private String username;
        private String roles;
        private String message;
        private boolean authenticated;
        private String sessionId;
        private String accessToken;
        private String email;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class TokenResponse {
        private String username;
        private boolean authenticated;
        private String message;
        private String accessToken;
        private String refreshToken;
        private Long expiresIn;
    }
}
