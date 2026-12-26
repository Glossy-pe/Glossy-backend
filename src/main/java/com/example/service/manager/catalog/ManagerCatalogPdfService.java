package com.example.service.manager.catalog;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Service
public class ManagerCatalogPdfService {

    private final ObjectMapper objectMapper = new ObjectMapper();

    private Path resolveWorkspaceRoot() {
        Path cwd = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        if (Files.exists(cwd.resolve("scripts/generate_catalog_pdf.py"))) {
            return cwd;
        }
        Path parent = cwd.getParent();
        if (parent != null && parent.getParent() != null
                && Files.exists(parent.getParent().resolve("scripts/generate_catalog_pdf.py"))) {
            return parent.getParent();
        }
        return Path.of("/Volumes/Disco Externo/Projects/Glossy");
    }

    private String normalizeEnv(String env) {
        return "local".equalsIgnoreCase(env) ? "local" : "prod";
    }

    public Mono<Map<String, Object>> getStatus(String env) {
        return runScript(List.of("--env", normalizeEnv(env), "--status"));
    }

    public Mono<Map<String, Object>> generate(String env, boolean force) {
        List<String> args = new ArrayList<>();
        args.add("--env");
        args.add(normalizeEnv(env));
        if (force) {
            args.add("--force");
        }
        return runScript(args);
    }

    public Mono<Map<String, Object>> openLocalFolder(String env) {
        String safeEnv = normalizeEnv(env);
        return Mono.fromCallable(() -> {
            Path root = resolveWorkspaceRoot();
            Path folder = root.resolve("backups/catalog").resolve(safeEnv);
            Files.createDirectories(folder);
            Process process = new ProcessBuilder(List.of("open", folder.toString())).start();
            int exit = process.waitFor();
            if (exit != 0) {
                throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR,
                        "No se pudo abrir la carpeta local.");
            }
            return Map.<String, Object>of(
                    "opened", true,
                    "env", safeEnv,
                    "folder", folder.toString()
            );
        }).subscribeOn(Schedulers.boundedElastic());
    }

    private Mono<Map<String, Object>> runScript(List<String> extraArgs) {
        return Mono.fromCallable(() -> {
            Path root = resolveWorkspaceRoot();
            Path script = root.resolve("scripts/generate_catalog_pdf.py");
            if (!Files.exists(script)) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "No se encontró el script generador en " + script);
            }
            List<String> cmd = new ArrayList<>();
            cmd.add("python3");
            cmd.add(script.toString());
            cmd.addAll(extraArgs);

            ProcessBuilder pb = new ProcessBuilder(cmd);
            pb.directory(root.toFile());
            pb.redirectErrorStream(false);
            Process process = pb.start();

            String stdout = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
            String stderr = new String(process.getErrorStream().readAllBytes(), StandardCharsets.UTF_8).trim();
            int exit = process.waitFor();
            if (exit != 0) {
                throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR,
                        stderr.isEmpty() ? "Error al ejecutar el generador de catálogo PDF." : stderr);
            }
            return objectMapper.readValue(stdout, new TypeReference<Map<String, Object>>() {});
        }).subscribeOn(Schedulers.boundedElastic());
    }
}
