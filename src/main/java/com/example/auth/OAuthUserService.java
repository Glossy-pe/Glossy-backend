package com.example.auth;

import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class OAuthUserService {

    private final OAuthUserRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    public Mono<OAuthUser> createUser(String username, String rawPassword, String email, Set<String> roles) {
        return userRepository.existsByUsername(username)
                .flatMap(exists -> {
                    if (exists) {
                        return Mono.error(new IllegalStateException("Username already exists"));
                    }
                    return userRepository.existsByEmailIgnoreCase(email);
                })
                .flatMap(emailExists -> {
                    if (emailExists) {
                        return Mono.error(new IllegalStateException("Email already exists"));
                    }
                    OAuthUser user = OAuthUser.builder()
                            .username(username)
                            .password(passwordEncoder.encode(rawPassword))
                            .email(email)
                            .name(username)
                            .enabled(true)
                            .passwordSet(true)
                            .cartJson("[]")
                            .roles(roles != null ? new HashSet<>(roles) : new HashSet<>(Set.of("USER")))
                            .build();
                    return userRepository.save(user);
                });
    }

    public Mono<OAuthUser> findByUsername(String username) {
        return userRepository.findByUsername(username)
                .switchIfEmpty(Mono.error(new RuntimeException("User not found")));
    }

    public Mono<OAuthUser> findByUsernameOptional(String username) {
        return userRepository.findByUsername(username);
    }

    public Mono<OAuthUser> findByEmail(String email) {
        return userRepository.findByEmailIgnoreCase(email);
    }

    public Mono<OAuthUser> findByGoogleSubject(String googleSubject) {
        return userRepository.findByGoogleSubject(googleSubject);
    }

    public Flux<OAuthUser> findAllCustomers() {
        return userRepository.findAllByRole("CUSTOMER");
    }

    public Mono<OAuthUser> save(OAuthUser user) {
        return userRepository.save(user);
    }

    public boolean matchesPassword(String rawPassword, String encodedPassword) {
        return passwordEncoder.matches(rawPassword == null ? "" : rawPassword, encodedPassword);
    }

    public Mono<OAuthUser> updateProfile(String username, String name, String email) {
        String cleanEmail = email == null ? "" : email.trim().toLowerCase();
        if (cleanEmail.isBlank()) {
            return Mono.error(new IllegalArgumentException("El correo es obligatorio"));
        }
        return findByUsername(username)
                .flatMap(user -> userRepository.existsByEmailIgnoreCaseAndIdNot(cleanEmail, user.getId())
                        .flatMap(exists -> {
                            if (exists) {
                                return Mono.error(new IllegalArgumentException("Ese correo ya está en uso"));
                            }
                            user.setName(name == null || name.isBlank() ? user.getUsername() : name.trim());
                            user.setEmail(cleanEmail);
                            return userRepository.save(user);
                        }));
    }

    public Mono<OAuthUser> updatePassword(String username, String currentPassword, String newPassword) {
        if (newPassword == null || newPassword.length() < 8) {
            return Mono.error(new IllegalArgumentException("La nueva contraseña debe tener al menos 8 caracteres"));
        }
        return findByUsername(username)
                .flatMap(user -> {
                    if (user.isPasswordSet() && !matchesPassword(currentPassword, user.getPassword())) {
                        return Mono.error(new IllegalArgumentException("La contraseña actual no es correcta"));
                    }
                    user.setPassword(passwordEncoder.encode(newPassword));
                    user.setPasswordSet(true);
                    return userRepository.save(user);
                });
    }

    public Mono<OAuthUser> updateGuestProfile(String username, Map<String, String> request) {
        String name = request.get("name");
        String email = request.get("email") == null ? "" : request.get("email").trim().toLowerCase();
        if (name == null || name.isBlank()) {
            return Mono.error(new IllegalArgumentException("El nombre es obligatorio"));
        }
        if (!email.matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")) {
            return Mono.error(new IllegalArgumentException("Ingresa un correo válido"));
        }
        return findByUsername(username)
                .flatMap(user -> userRepository.existsByEmailIgnoreCaseAndIdNot(email, user.getId())
                        .flatMap(exists -> {
                            if (exists) {
                                return Mono.error(new IllegalArgumentException("Ese correo ya está en uso"));
                            }
                            user.setName(name.trim());
                            user.setEmail(email);
                            user.setPhone(cleanOptional(request.get("phone")));
                            user.setDni(cleanOptional(request.get("dni")));
                            user.setAddress(cleanOptional(request.get("address")));
                            return userRepository.save(user);
                        }));
    }

    private String cleanOptional(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
