package com.example.auth;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.HashSet;
import java.util.Set;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OAuthUser {
    private Long id;
    private String username;
    private String password;
    private String email;
    private String name;
    private String phone;
    private String dni;
    private String address;
    private String googleSubject;
    @Builder.Default
    private boolean passwordSet = true;
    @Builder.Default
    private String cartJson = "[]";
    @Builder.Default
    private boolean enabled = true;
    @Builder.Default
    private Set<String> roles = new HashSet<>();
}
