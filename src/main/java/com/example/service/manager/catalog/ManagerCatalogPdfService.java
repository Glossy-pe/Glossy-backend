package com.example.service.manager.catalog;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lowagie.text.Chunk;
import com.lowagie.text.Document;
import com.lowagie.text.Element;
import com.lowagie.text.Font;
import com.lowagie.text.Image;
import com.lowagie.text.Paragraph;
import com.lowagie.text.Phrase;
import com.lowagie.text.Rectangle;
import com.lowagie.text.pdf.ColumnText;
import com.lowagie.text.pdf.PdfContentByte;
import com.lowagie.text.pdf.PdfGState;
import com.lowagie.text.pdf.PdfImportedPage;
import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.PdfWriter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.async.AsyncRequestBody;
import software.amazon.awssdk.core.async.AsyncResponseTransformer;
import software.amazon.awssdk.services.s3.S3AsyncClient;
import software.amazon.awssdk.services.s3.model.Delete;
import software.amazon.awssdk.services.s3.model.DeleteObjectsRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Response;
import software.amazon.awssdk.services.s3.model.ObjectIdentifier;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Object;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.Normalizer;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

@Service
public class ManagerCatalogPdfService {

    private static final Logger log = LoggerFactory.getLogger(ManagerCatalogPdfService.class);

    private static final float PAGE_W = 540f;
    private static final float PAGE_H = 960f;
    private static final int MAX_TONES_PER_PAGE = 6;
    private static final String DEFAULT_CATALOG_PUBLIC_BASE = "https://img.mimarca.pe";

    private static final Color BG_CREAM_PINK = new Color(255, 248, 250);
    private static final Color BG_COVER_PINK = new Color(255, 229, 238);
    private static final Color PINK_BAR = new Color(255, 176, 194);
    private static final Color PINK_BORDER = new Color(255, 221, 228);
    private static final Color PINK_STRONG = new Color(241, 76, 143);
    private static final Color PINK_TEXT_DARK = new Color(194, 24, 91);
    private static final Color TEXT_DARK = new Color(34, 34, 34);
    private static final Color TEXT_MUTED = new Color(120, 120, 120);
    private static final Color GRAY_PLACEHOLDER = new Color(245, 246, 248);
    private static final Color GRAY_BORDER = new Color(209, 213, 219);

    private static final String QUERY_SQL = """
            WITH eligible_products AS (
                SELECT p.id
                FROM product p
                WHERE COALESCE(p.deleted, false) = false
                  AND p.active = true
                  AND EXISTS (
                      SELECT 1 FROM product_variant pv
                      WHERE pv.product_id = p.id
                        AND COALESCE(pv.deleted, false) = false
                        AND pv.active = true
                        AND pv.stock > 0
                  )
                  AND EXISTS (
                      SELECT 1 FROM product_variant pv
                      JOIN product_variant_image pvi ON pvi.product_variant_id = pv.id
                      WHERE pv.product_id = p.id
                        AND COALESCE(pv.deleted, false) = false
                        AND pv.active = true
                        AND COALESCE(pvi.deleted, false) = false
                        AND COALESCE(pvi.resource_type, 'image') = 'image'
                  )
            )
            SELECT COALESCE(json_agg(prod ORDER BY prod.category_name, prod.brand_name NULLS LAST, prod.name, prod.id), '[]'::json)::text AS payload
            FROM (
                SELECT
                    p.id,
                    TRIM(p.name) AS name,
                    p.category_id,
                    COALESCE(c.name, 'Otros') AS category_name,
                    c.image AS category_image,
                    TRIM(COALESCE(b.name, '')) AS brand_name,
                    (
                        SELECT pi.url
                        FROM product_image pi
                        WHERE pi.product_id = p.id
                        ORDER BY COALESCE(pi.main_image, false) DESC, COALESCE(pi.position, 999) ASC, pi.id ASC
                        LIMIT 1
                    ) AS main_image_url,
                    (
                        SELECT COALESCE(json_agg(DISTINCT lbl ORDER BY lbl), '[]'::json)
                        FROM (
                            SELECT NULLIF(NULLIF(TRIM(p.label), ''), 'NA') AS lbl
                            UNION
                            SELECT l.name AS lbl
                            FROM product_label pl
                            JOIN label l ON l.id = pl.label_id
                            WHERE pl.product_id = p.id
                            UNION
                            SELECT cfv.name AS lbl
                            FROM product_facet_value pfv
                            JOIN catalog_facet_value cfv ON cfv.id = pfv.facet_value_id
                            WHERE pfv.product_id = p.id
                        ) t
                        WHERE lbl IS NOT NULL AND UPPER(lbl) NOT IN ('NA', 'N/A')
                    ) AS labels,
                    (
                        SELECT COALESCE(json_agg(
                            json_build_object(
                                'id', pv.id,
                                'tone_name', pv.tone_name,
                                'price', pv.price,
                                'stock', pv.stock,
                                'out_of_stock', (pv.stock <= 0),
                                'image_url', (
                                    SELECT pvi.url
                                    FROM product_variant_image pvi
                                    WHERE pvi.product_variant_id = pv.id
                                      AND COALESCE(pvi.deleted, false) = false
                                      AND COALESCE(pvi.resource_type, 'image') = 'image'
                                    ORDER BY COALESCE(pvi.main_image, false) DESC, COALESCE(pvi.position, 999) ASC, pvi.id ASC
                                    LIMIT 1
                                )
                            ) ORDER BY COALESCE(pv.position, 999), pv.id
                        ), '[]'::json)
                        FROM product_variant pv
                        WHERE pv.product_id = p.id
                          AND COALESCE(pv.deleted, false) = false
                          AND pv.active = true
                    ) AS variants
                FROM product p
                JOIN eligible_products ep ON ep.id = p.id
                LEFT JOIN category c ON c.id = p.category_id
                LEFT JOIN brand b ON b.id = p.brand_id
            ) prod
            """;

    private final DatabaseClient databaseClient;
    private final S3AsyncClient r2Client;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(6))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();
    private final ConcurrentHashMap<String, byte[]> jpegCache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, JobProgress> jobs = new ConcurrentHashMap<>();
    private final ExecutorService jobExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "catalog-pdf-worker");
        t.setDaemon(true);
        return t;
    });

    private static final class CancelledException extends RuntimeException {
        CancelledException() { super("Proceso cancelado por el usuario"); }
    }

    private static final class JobProgress {
        final String jobId;
        final String env;
        volatile String status; // IDLE, RUNNING, COMPLETED, UP_TO_DATE, CANCELLED, FAILED
        volatile String phase;
        volatile String currentCategory;
        volatile int completedCategories;
        volatile int totalCategories;
        volatile int downloadedImages;
        volatile int totalImages;
        volatile String startedAt;
        volatile String finishedAt;
        volatile String error;
        volatile Map<String, Object> summary;
        volatile boolean cancelRequested;
        volatile Future<?> future;

        JobProgress(String env) {
            this.jobId = UUID.randomUUID().toString();
            this.env = env;
            this.status = "RUNNING";
            this.phase = "Iniciando generación de catálogo...";
            this.startedAt = LocalDateTime.now().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME);
        }

        Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("job_id", jobId);
            m.put("env", env);
            m.put("status", status);
            m.put("phase", phase);
            m.put("current_category", currentCategory);
            m.put("completed_categories", completedCategories);
            m.put("total_categories", totalCategories);
            m.put("downloaded_images", downloadedImages);
            m.put("total_images", totalImages);
            m.put("started_at", startedAt);
            m.put("finished_at", finishedAt);
            m.put("error", error);
            m.put("cancel_requested", cancelRequested);
            m.put("summary", summary);
            return m;
        }
    }

    private void checkCancelled(JobProgress job) {
        if (job.cancelRequested || Thread.currentThread().isInterrupted()) {
            throw new CancelledException();
        }
    }

    @Value("${cloudflare.r2.bucket:glossyr2}")
    private String bucket;

    @Value("${cloudflare.r2.catalog-public-url:" + DEFAULT_CATALOG_PUBLIC_BASE + "}")
    private String catalogPublicUrl;

    public ManagerCatalogPdfService(DatabaseClient databaseClient, S3AsyncClient r2Client) {
        this.databaseClient = databaseClient;
        this.r2Client = r2Client;
    }

    private String normalizeEnv(String env) {
        return "local".equalsIgnoreCase(env) ? "local" : "prod";
    }

    private String r2Prefix(String env) {
        return "prod".equals(normalizeEnv(env)) ? "catalog/prod" : "catalog/dev";
    }

    private String publicBase() {
        String base = (catalogPublicUrl == null || catalogPublicUrl.isBlank())
                ? DEFAULT_CATALOG_PUBLIC_BASE
                : catalogPublicUrl.trim();
        return base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
    }

    public Mono<Map<String, Object>> getStatus(String env) {
        String safeEnv = normalizeEnv(env);
        String prefix = r2Prefix(safeEnv);
        return Mono.zip(fetchEligibleProducts(), readStateFromR2(prefix))
                .map(tuple -> {
                    Map<String, Object> resp = buildStatusResponse(safeEnv, prefix, tuple.getT1(), tuple.getT2());
                    resp.put("job", getJobStatus(safeEnv));
                    return resp;
                });
    }

    public Map<String, Object> getJobStatus(String env) {
        String safeEnv = normalizeEnv(env);
        JobProgress job = jobs.get(safeEnv);
        if (job == null) {
            Map<String, Object> idle = new LinkedHashMap<>();
            idle.put("env", safeEnv);
            idle.put("status", "IDLE");
            idle.put("phase", "");
            idle.put("completed_categories", 0);
            idle.put("total_categories", 0);
            idle.put("downloaded_images", 0);
            idle.put("total_images", 0);
            return idle;
        }
        return job.toMap();
    }

    public Map<String, Object> cancelGeneration(String env) {
        String safeEnv = normalizeEnv(env);
        JobProgress job;
        synchronized (jobs) {
            job = jobs.get(safeEnv);
            if (job == null || !"RUNNING".equals(job.status)) {
                return getJobStatus(safeEnv);
            }
            job.cancelRequested = true;
            job.phase = "Cancelando proceso...";
            Future<?> fut = job.future;
            if (fut != null) {
                fut.cancel(true);
            }
        }
        return job.toMap();
    }

    public Mono<Map<String, Object>> resetCatalog(String env) {
        String safeEnv = normalizeEnv(env);
        String prefix = r2Prefix(safeEnv);

        synchronized (jobs) {
            JobProgress existing = jobs.get(safeEnv);
            if (existing != null && "RUNNING".equals(existing.status)) {
                return Mono.error(new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Hay una generación en curso. Cancélala primero antes de eliminar los PDFs."
                ));
            }
        }

        return Mono.fromCallable(() -> {
            int deletedCount = deletePrefixFromR2(prefix + "/");
            jobs.remove(safeEnv);
            jpegCache.clear();
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("status", "ok");
            out.put("env", safeEnv);
            out.put("deleted_count", deletedCount);
            out.put("message", "Se eliminaron " + deletedCount + " archivos de " + prefix + "/. Listo para empezar de 0.");
            return out;
        }).subscribeOn(Schedulers.boundedElastic());
    }

    public Mono<Map<String, Object>> startGeneration(String env, boolean force) {
        return startGeneration(env, force, null);
    }

    public Mono<Map<String, Object>> startGeneration(String env, boolean force, List<String> selectedCategories) {
        String safeEnv = normalizeEnv(env);
        String prefix = r2Prefix(safeEnv);
        List<String> cleanSelected = selectedCategories == null
                ? List.of()
                : selectedCategories.stream()
                        .filter(s -> s != null && !s.isBlank())
                        .map(String::trim)
                        .distinct()
                        .toList();

        final JobProgress job;
        synchronized (jobs) {
            JobProgress existing = jobs.get(safeEnv);
            if (existing != null && "RUNNING".equals(existing.status)) {
                Map<String, Object> resp = new LinkedHashMap<>();
                resp.put("status", "RUNNING");
                resp.put("message", "Ya hay una generación en curso.");
                resp.put("job", existing.toMap());
                return Mono.just(resp);
            }
            job = new JobProgress(safeEnv);
            jobs.put(safeEnv, job);
        }

        job.future = jobExecutor.submit(() -> {
            try {
                checkCancelled(job);
                job.phase = "Consultando productos y estado actual...";
                List<Map<String, Object>> products = fetchEligibleProducts().block(Duration.ofSeconds(30));
                if (products == null) products = List.of();
                checkCancelled(job);
                Map<String, Object> state = readStateFromR2(prefix).block(Duration.ofSeconds(20));
                if (state == null) state = new HashMap<>();
                checkCancelled(job);

                Map<String, Object> summary = runGeneration(safeEnv, prefix, products, state, force, cleanSelected, job);
                checkCancelled(job);
                job.summary = summary;
                if ("up_to_date".equals(summary.get("status"))) {
                    job.status = "UP_TO_DATE";
                    job.phase = "Todas las categorías ya estaban al día.";
                } else {
                    job.status = "COMPLETED";
                    job.phase = "Catálogo PDF actualizado y publicado en R2.";
                }
            } catch (CancelledException ce) {
                job.status = "CANCELLED";
                job.phase = "Generación cancelada por el usuario.";
                job.error = null;
            } catch (Throwable t) {
                if (job.cancelRequested || t instanceof InterruptedException || Thread.currentThread().isInterrupted()) {
                    job.status = "CANCELLED";
                    job.phase = "Generación cancelada por el usuario.";
                    job.error = null;
                } else {
                    log.error("Error generando catálogo PDF (env={}, force={})", safeEnv, force, t);
                    Throwable root = t;
                    while (root.getCause() != null && root.getCause() != root) {
                        root = root.getCause();
                    }
                    String msg = root.getMessage();
                    job.status = "FAILED";
                    job.phase = "Error durante la generación";
                    job.error = root.getClass().getSimpleName() + (msg != null && !msg.isBlank() ? ": " + msg : "");
                }
            } finally {
                jpegCache.clear();
                job.finishedAt = LocalDateTime.now().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME);
            }
        });

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("status", "RUNNING");
        resp.put("message", "Generación iniciada en segundo plano.");
        resp.put("job", job.toMap());
        return Mono.just(resp);
    }

    public Mono<Map<String, Object>> generate(String env, boolean force) {
        return startGeneration(env, force);
    }

    // ── DB & R2 I/O ──────────────────────────────────────────────────────────

    private Mono<List<Map<String, Object>>> fetchEligibleProducts() {
        return databaseClient.sql(QUERY_SQL)
                .map((row, meta) -> row.get("payload", String.class))
                .one()
                .defaultIfEmpty("[]")
                .map(json -> {
                    try {
                        return objectMapper.readValue(json, new TypeReference<List<Map<String, Object>>>() {});
                    } catch (Exception e) {
                        throw new IllegalStateException("Error leyendo productos para catálogo PDF", e);
                    }
                });
    }

    private Mono<Map<String, Object>> readStateFromR2(String prefix) {
        GetObjectRequest req = GetObjectRequest.builder()
                .bucket(bucket)
                .key(prefix + "/state.json")
                .build();
        return Mono.fromFuture(r2Client.getObject(req, AsyncResponseTransformer.toBytes()))
                .map(ResponseBytes::asUtf8String)
                .map(json -> {
                    try {
                        return objectMapper.readValue(json, new TypeReference<Map<String, Object>>() {});
                    } catch (Exception e) {
                        return new HashMap<String, Object>();
                    }
                })
                .onErrorResume(err -> Mono.just(new HashMap<>()));
    }

    private byte[] downloadBytesFromR2(String key) {
        try {
            GetObjectRequest req = GetObjectRequest.builder()
                    .bucket(bucket)
                    .key(key)
                    .build();
            ResponseBytes<GetObjectResponse> res = r2Client.getObject(req, AsyncResponseTransformer.toBytes())
                    .get(15, TimeUnit.SECONDS);
            return res != null ? res.asByteArray() : null;
        } catch (Exception e) {
            return null;
        }
    }

    private int deletePrefixFromR2(String keyPrefix) {
        int deleted = 0;
        String continuationToken = null;
        do {
            ListObjectsV2Request.Builder listReq = ListObjectsV2Request.builder()
                    .bucket(bucket)
                    .prefix(keyPrefix)
                    .maxKeys(1000);
            if (continuationToken != null) {
                listReq.continuationToken(continuationToken);
            }
            ListObjectsV2Response listResp = r2Client.listObjectsV2(listReq.build()).join();
            List<S3Object> contents = listResp.contents();
            if (contents != null && !contents.isEmpty()) {
                List<ObjectIdentifier> ids = contents.stream()
                        .map(obj -> ObjectIdentifier.builder().key(obj.key()).build())
                        .toList();
                DeleteObjectsRequest delReq = DeleteObjectsRequest.builder()
                        .bucket(bucket)
                        .delete(Delete.builder().objects(ids).quiet(true).build())
                        .build();
                r2Client.deleteObjects(delReq).join();
                deleted += ids.size();
            }
            continuationToken = Boolean.TRUE.equals(listResp.isTruncated()) ? listResp.nextContinuationToken() : null;
        } while (continuationToken != null);
        return deleted;
    }

    private void uploadBytesToR2(String key, byte[] bytes, String contentType) {
        PutObjectRequest req = PutObjectRequest.builder()
                .bucket(bucket)
                .key(key)
                .contentType(contentType)
                .cacheControl("no-cache, max-age=60")
                .build();
        r2Client.putObject(req, AsyncRequestBody.fromBytes(bytes)).join();
    }

    // ── Diff & Status ────────────────────────────────────────────────────────

    @SuppressWarnings("unchecked")
    private Map<String, Object> buildStatusResponse(
            String env, String prefix, List<Map<String, Object>> products, Map<String, Object> state) {
        DiffResult diff = computeDiff(products, state, prefix);
        String folderUrl = publicBase() + "/" + prefix + "/index.html";
        int totalPages = diff.categoriesStatus.stream()
                .mapToInt(c -> c.get("pages") instanceof Number n ? n.intValue() : 0)
                .sum();

        List<Map<String, Object>> cleanCats = new ArrayList<>();
        for (Map<String, Object> c : diff.categoriesStatus) {
            Map<String, Object> copy = new LinkedHashMap<>(c);
            copy.remove("fingerprint");
            cleanCats.add(copy);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("status", "ok");
        out.put("env", env);
        out.put("folder_url", folderUrl);
        out.put("public_url", folderUrl);
        out.put("last_generated_at", state.get("generated_at"));
        out.put("products_count", products.size());
        out.put("categories_count", cleanCats.size());
        out.put("total_pages", totalPages > 0 ? totalPages : null);
        out.put("pdf_exists", state.get("generated_at") != null);
        out.put("pending_count", diff.toAdd.size() + diff.toUpdate.size() + diff.toRemove.size());
        out.put("dirty_categories_count", diff.dirtySlugs.size());
        out.put("categories", cleanCats);
        out.put("to_add", diff.toAdd);
        out.put("to_update", diff.toUpdate);
        out.put("to_remove", diff.toRemove);
        out.put("missing_images_count", diff.missingImages.size());
        out.put("missing_images", diff.missingImages);
        return out;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> runGeneration(
            String env,
            String prefix,
            List<Map<String, Object>> products,
            Map<String, Object> state,
            boolean force,
            List<String> selectedCategories,
            JobProgress job) throws Exception {
        DiffResult diff = computeDiff(products, state, prefix);
        String folderUrl = publicBase() + "/" + prefix + "/index.html";

        Set<String> allValidSlugs = new LinkedHashSet<>();
        for (Map<String, Object> c : diff.categoriesStatus) {
            allValidSlugs.add(String.valueOf(c.get("slug")));
        }

        Set<String> targetSlugs = new LinkedHashSet<>();
        if (selectedCategories != null && !selectedCategories.isEmpty()) {
            for (String s : selectedCategories) {
                if (allValidSlugs.contains(s)) targetSlugs.add(s);
            }
        } else if (force) {
            targetSlugs.addAll(allValidSlugs);
        } else {
            targetSlugs.addAll(diff.dirtySlugs);
        }

        if (targetSlugs.isEmpty() && state.get("generated_at") != null) {
            Map<String, Object> upToDate = new LinkedHashMap<>();
            upToDate.put("status", "up_to_date");
            upToDate.put("env", env);
            upToDate.put("message", "Todas las categorías están al día.");
            upToDate.put("folder_url", folderUrl);
            upToDate.put("public_url", folderUrl);
            upToDate.put("products_count", products.size());
            upToDate.put("categories_count", diff.categoriesStatus.size());
            upToDate.put("updated_categories", List.of());
            upToDate.put("pending_count", 0);
            upToDate.put("missing_images_count", diff.missingImages.size());
            upToDate.put("last_generated_at", state.get("generated_at"));
            return upToDate;
        }

        job.totalCategories = targetSlugs.size();
        job.completedCategories = 0;

        Map<String, Object> prevCats = asMap(state.get("categories"));
        Map<String, Object> prevProds = asMap(state.get("products"));

        // Separate products in dirty categories into:
        //  1) unchanged products that already have a cached mini-PDF in R2
        //  2) changed/new products that must be freshly rendered
        List<Map<String, Object>> productsToFetchCache = new ArrayList<>();
        List<Map<String, Object>> productsToRender = new ArrayList<>();
        Map<String, String> productCategoryMap = new LinkedHashMap<>();

        for (Map.Entry<String, List<Map<String, Object>>> entry : diff.byCategory.entrySet()) {
            String catName = entry.getKey();
            if (!targetSlugs.contains(slugify(catName))) continue;
            for (Map<String, Object> p : entry.getValue()) {
                String pid = String.valueOf(p.get("id"));
                productCategoryMap.put(pid, catName);
                Map<String, Object> prevP = asMap(prevProds.get(pid));
                String currFp = productFingerprint(p);
                boolean canReuseCache = !force
                        && !prevP.isEmpty()
                        && currFp.equals(prevP.get("fingerprint"))
                        && Boolean.TRUE.equals(prevP.get("pdf_cached"));
                if (canReuseCache) {
                    productsToFetchCache.add(p);
                } else {
                    productsToRender.add(p);
                }
            }
        }

        // Download cached mini-PDFs from R2 in parallel for unchanged products
        ConcurrentHashMap<String, byte[]> productPdfMap = new ConcurrentHashMap<>();
        if (!productsToFetchCache.isEmpty()) {
            job.phase = "Cargando " + productsToFetchCache.size() + " productos sin cambios desde caché R2...";
            ExecutorService cachePool = Executors.newFixedThreadPool(8);
            try {
                List<Map.Entry<Map<String, Object>, Future<Boolean>>> cacheFutures = new ArrayList<>();
                for (Map<String, Object> p : productsToFetchCache) {
                    Future<Boolean> fut = cachePool.submit(() -> {
                        String pid = String.valueOf(p.get("id"));
                        byte[] cached = downloadBytesFromR2(prefix + "/products/" + pid + ".pdf");
                        if (cached != null && cached.length > 0) {
                            productPdfMap.put(pid, cached);
                            return true;
                        }
                        return false;
                    });
                    cacheFutures.add(Map.entry(p, fut));
                }
                for (Map.Entry<Map<String, Object>, Future<Boolean>> entry : cacheFutures) {
                    checkCancelled(job);
                    boolean ok = false;
                    try {
                        ok = Boolean.TRUE.equals(entry.getValue().get(20, TimeUnit.SECONDS));
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        throw new CancelledException();
                    } catch (Exception ignored) {
                    }
                    if (!ok) productsToRender.add(entry.getKey());
                }
            } finally {
                cachePool.shutdownNow();
            }
        }
        int reusedProductsCount = productPdfMap.size();

        // Prefetch images ONLY for products that actually need rendering
        Set<String> urlsToFetch = new LinkedHashSet<>();
        for (Map<String, Object> p : productsToRender) {
            String mainUrl = asString(p.get("main_image_url"));
            if (!mainUrl.isEmpty()) urlsToFetch.add(mainUrl);
            for (Map<String, Object> v : asList(p.get("variants"))) {
                String vUrl = asString(v.get("image_url"));
                if (!vUrl.isEmpty()) urlsToFetch.add(vUrl);
            }
        }
        if (!urlsToFetch.isEmpty()) {
            job.phase = "Descargando imágenes de " + productsToRender.size() + " productos modificados...";
            prefetchImages(urlsToFetch, job);
        }

        // Render and cache mini-PDFs ONLY for changed/new products
        Set<String> newlyCachedProductIds = ConcurrentHashMap.newKeySet();
        if (!productsToRender.isEmpty()) {
            int totalToRender = productsToRender.size();
            for (int i = 0; i < totalToRender; i++) {
                checkCancelled(job);
                Map<String, Object> p = productsToRender.get(i);
                String pid = String.valueOf(p.get("id"));
                String catName = productCategoryMap.getOrDefault(pid, asString(p.get("category_name")));
                job.phase = "Renderizando producto " + (i + 1) + "/" + totalToRender + ": " + asString(p.get("name"));
                byte[] prodPdf = renderProductPdf(catName, p);
                checkCancelled(job);
                productPdfMap.put(pid, prodPdf);
                uploadBytesToR2(prefix + "/products/" + pid + ".pdf", prodPdf, "application/pdf");
                newlyCachedProductIds.add(pid);
            }
        }
        int renderedProductsCount = productsToRender.size();

        byte[] introPage1 = readClasspathBytes("catalog/page1.jpg");
        byte[] introPage2 = readClasspathBytes("catalog/page2.jpg");

        String nowIso = LocalDateTime.now().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME);
        if (nowIso.length() > 19) nowIso = nowIso.substring(0, 19);

        Map<String, Object> finalCategoriesState = new LinkedHashMap<>();
        List<Map<String, Object>> categoriesForIndex = new ArrayList<>();
        List<String> updatedNames = new ArrayList<>();

        for (Map<String, Object> c : diff.categoriesStatus) {
            String slug = asString(c.get("slug"));
            String name = asString(c.get("name"));
            String filename = asString(c.get("filename"));
            Integer pagesVal;
            Double sizeMb;

            String effectiveFingerprint;
            boolean includeInPublicIndex;

            if (targetSlugs.contains(slug)) {
                checkCancelled(job);
                job.currentCategory = name;
                job.phase = "Ensamblando y subiendo " + name + " (" + (job.completedCategories + 1) + "/" + job.totalCategories + ")...";
                List<Map<String, Object>> catProducts = diff.byCategory.getOrDefault(name, List.of());
                PdfRenderResult rendered = assembleCategoryPdf(name, catProducts, productPdfMap, introPage1, introPage2);
                checkCancelled(job);
                uploadBytesToR2(prefix + "/" + filename, rendered.pdfBytes, "application/pdf");
                pagesVal = rendered.pageCount;
                sizeMb = Math.round((rendered.pdfBytes.length / (1024.0 * 1024.0)) * 100.0) / 100.0;
                effectiveFingerprint = asString(c.get("fingerprint"));
                includeInPublicIndex = true;
                updatedNames.add(name);
                job.completedCategories++;
            } else {
                Map<String, Object> prevC = asMap(prevCats.get(slug));
                pagesVal = prevC.get("pages") instanceof Number n ? n.intValue() : null;
                sizeMb = prevC.get("pdf_size_mb") instanceof Number n ? n.doubleValue() : null;
                effectiveFingerprint = prevC.isEmpty() ? null : asString(prevC.get("fingerprint"));
                includeInPublicIndex = !prevC.isEmpty();
            }

            if (includeInPublicIndex) {
                Map<String, Object> catEntry = new LinkedHashMap<>();
                catEntry.put("slug", slug);
                catEntry.put("name", name);
                catEntry.put("image", c.get("image"));
                catEntry.put("filename", filename);
                catEntry.put("public_url", publicBase() + "/" + prefix + "/" + filename);
                catEntry.put("products_count", c.get("products_count"));
                catEntry.put("brands", c.get("brands"));
                catEntry.put("labels", c.get("labels"));
                catEntry.put("pages", pagesVal);
                catEntry.put("pdf_size_mb", sizeMb);
                catEntry.put("fingerprint", effectiveFingerprint);
                finalCategoriesState.put(slug, catEntry);

                Map<String, Object> publicCat = new LinkedHashMap<>(catEntry);
                publicCat.remove("fingerprint");
                categoriesForIndex.add(publicCat);
            }
        }

        // Upload simple visual HTML folder (with category images, NO brands/labels)
        checkCancelled(job);
        job.currentCategory = null;
        job.phase = "Publicando carpeta visual y estado en Cloudflare R2...";
        String indexHtml = buildSimpleFolderHtml(env, categoriesForIndex, nowIso);
        uploadBytesToR2(prefix + "/index.html", indexHtml.getBytes(StandardCharsets.UTF_8), "text/html; charset=utf-8");

        // Upload manifest.json
        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("env", env);
        manifest.put("generated_at", nowIso);
        manifest.put("folder_url", folderUrl);
        manifest.put("products_count", products.size());
        manifest.put("categories_count", categoriesForIndex.size());
        manifest.put("categories", categoriesForIndex);
        uploadBytesToR2(prefix + "/manifest.json",
                objectMapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(manifest),
                "application/json; charset=utf-8");

        // Persist state.json in R2 (preserving previous state for unselected categories)
        Map<String, Object> productsState = new LinkedHashMap<>();
        for (Map<String, Object> p : products) {
            String pid = String.valueOf(p.get("id"));
            String catSlug = slugify(asString(p.get("category_name")));
            Map<String, Object> prevP = asMap(prevProds.get(pid));
            if (targetSlugs.contains(catSlug)) {
                String fp = productFingerprint(p);
                boolean isCached = newlyCachedProductIds.contains(pid)
                        || productPdfMap.containsKey(pid)
                        || (fp.equals(prevP.get("fingerprint")) && Boolean.TRUE.equals(prevP.get("pdf_cached")));
                Map<String, Object> ps = new LinkedHashMap<>();
                ps.put("name", p.get("name"));
                ps.put("category_name", p.get("category_name"));
                ps.put("fingerprint", fp);
                ps.put("pdf_cached", isCached);
                productsState.put(pid, ps);
            } else if (!prevP.isEmpty()) {
                productsState.put(pid, new LinkedHashMap<>(prevP));
            }
        }
        Map<String, Object> newState = new LinkedHashMap<>();
        newState.put("env", env);
        newState.put("generated_at", nowIso);
        newState.put("folder_url", folderUrl);
        newState.put("products_count", products.size());
        newState.put("categories_count", finalCategoriesState.size());
        newState.put("categories", finalCategoriesState);
        newState.put("products", productsState);
        uploadBytesToR2(prefix + "/state.json",
                objectMapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(newState),
                "application/json; charset=utf-8");

        int totalPages = categoriesForIndex.stream()
                .mapToInt(c -> c.get("pages") instanceof Number n ? n.intValue() : 0)
                .sum();

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("status", "ok");
        summary.put("env", env);
        summary.put("folder_url", folderUrl);
        summary.put("public_url", folderUrl);
        summary.put("products_count", products.size());
        summary.put("categories_count", categoriesForIndex.size());
        summary.put("total_pages", totalPages);
        summary.put("updated_categories", updatedNames);
        summary.put("rendered_products_count", renderedProductsCount);
        summary.put("reused_products_count", reusedProductsCount);
        summary.put("categories", categoriesForIndex);
        summary.put("missing_images_count", diff.missingImages.size());
        summary.put("last_generated_at", nowIso);
        return summary;
    }

    // ── Pure-Java PDF Rendering (OpenPDF) ────────────────────────────────────

    private byte[] renderProductPdf(String catName, Map<String, Object> product) throws Exception {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        Document doc = new Document(new Rectangle(PAGE_W, PAGE_H), 0, 0, 0, 0);
        PdfWriter writer = PdfWriter.getInstance(doc, baos);
        doc.open();

        List<Map<String, Object>> variants = asList(product.get("variants"));
        List<List<Map<String, Object>>> toneChunks = chunkList(variants, MAX_TONES_PER_PAGE);
        int totalParts = toneChunks.size();

        for (int partIdx = 0; partIdx < totalParts; partIdx++) {
            if (partIdx > 0) doc.newPage();
            drawProductPage(
                    writer,
                    catName,
                    product,
                    toneChunks.get(partIdx),
                    partIdx + 1,
                    totalParts,
                    List.of()
            );
        }

        doc.close();
        return baos.toByteArray();
    }

    private PdfRenderResult assembleCategoryPdf(
            String catName,
            List<Map<String, Object>> catProducts,
            Map<String, byte[]> productPdfMap,
            byte[] introPage1,
            byte[] introPage2) throws Exception {

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        Document doc = new Document(new Rectangle(PAGE_W, PAGE_H), 0, 0, 0, 0);
        PdfWriter writer = PdfWriter.getInstance(doc, baos);
        doc.open();

        List<PdfReader> openReaders = new ArrayList<>();
        int pages = 0;
        try {
            // Pages 1 & 2: Canva cover + shipping info
            if (introPage1 != null) {
                drawIntroPage(doc, writer, introPage1);
                pages++;
            }
            if (introPage2 != null) {
                doc.newPage();
                drawIntroPage(doc, writer, introPage2);
                pages++;
            }

            // Page 3: Category Cover + Clickable Brands & Labels Index (NO product list)
            if (pages > 0) doc.newPage();
            drawCategoryIndexPage(writer, catName, catProducts);
            pages++;

            // Assemble cached per-product mini-PDFs + register clickable index destinations
            Set<String> seenBrands = new HashSet<>();
            Set<String> seenLabels = new HashSet<>();

            for (Map<String, Object> p : catProducts) {
                String pid = String.valueOf(p.get("id"));
                String rawBrand = asString(p.get("brand_name")).trim();
                List<String> labels = asStringList(p.get("labels"));

                List<String> destinations = new ArrayList<>();
                if (!rawBrand.isEmpty()) {
                    String bSlug = slugify(rawBrand);
                    if (seenBrands.add(bSlug)) destinations.add("brand-" + bSlug);
                }
                for (String l : labels) {
                    String lSlug = slugify(l);
                    if (seenLabels.add(lSlug)) destinations.add("tag-" + lSlug);
                }

                byte[] prodPdfBytes = productPdfMap.get(pid);
                if (prodPdfBytes != null && prodPdfBytes.length > 0) {
                    PdfReader reader = new PdfReader(prodPdfBytes);
                    openReaders.add(reader);
                    int numPages = reader.getNumberOfPages();
                    for (int pageNum = 1; pageNum <= numPages; pageNum++) {
                        doc.newPage();
                        PdfContentByte cb = writer.getDirectContent();
                        PdfImportedPage imported = writer.getImportedPage(reader, pageNum);
                        cb.addTemplate(imported, 0, 0);
                        if (pageNum == 1 && !destinations.isEmpty()) {
                            registerLocalDestinations(cb, destinations);
                        }
                        pages++;
                    }
                } else {
                    // Fallback: render directly if somehow missing from map
                    List<Map<String, Object>> variants = asList(p.get("variants"));
                    List<List<Map<String, Object>>> toneChunks = chunkList(variants, MAX_TONES_PER_PAGE);
                    int totalParts = toneChunks.size();
                    for (int partIdx = 0; partIdx < totalParts; partIdx++) {
                        doc.newPage();
                        drawProductPage(
                                writer,
                                catName,
                                p,
                                toneChunks.get(partIdx),
                                partIdx + 1,
                                totalParts,
                                partIdx == 0 ? destinations : List.of()
                        );
                        pages++;
                    }
                }
            }

            doc.close();
        } finally {
            for (PdfReader r : openReaders) {
                try {
                    r.close();
                } catch (Exception ignored) {
                }
            }
        }

        return new PdfRenderResult(baos.toByteArray(), pages);
    }

    private void registerLocalDestinations(PdfContentByte cb, List<String> destinations) throws Exception {
        ColumnText destCt = new ColumnText(cb);
        destCt.setSimpleColumn(10f, PAGE_H - 30f, 50f, PAGE_H - 10f);
        Paragraph pDest = new Paragraph();
        for (String d : destinations) {
            Chunk c = new Chunk(" ");
            c.setLocalDestination(d);
            pDest.add(c);
        }
        destCt.addElement(pDest);
        destCt.go();
    }

    private void drawIntroPage(Document doc, PdfWriter writer, byte[] jpgBytes) throws Exception {
        PdfContentByte cb = writer.getDirectContent();
        fillRect(cb, 0, 0, PAGE_W, PAGE_H, Color.WHITE);
        Image img = Image.getInstance(jpgBytes);
        img.scaleToFit(PAGE_W, PAGE_H);
        float x = (PAGE_W - img.getScaledWidth()) / 2f;
        float y = (PAGE_H - img.getScaledHeight()) / 2f;
        img.setAbsolutePosition(x, y);
        cb.addImage(img);
    }

    private void drawCategoryIndexPage(PdfWriter writer, String catName, List<Map<String, Object>> catProducts) throws Exception {
        PdfContentByte cb = writer.getDirectContent();
        fillRect(cb, 0, 0, PAGE_W, PAGE_H, BG_COVER_PINK);
        fillRect(cb, 0, PAGE_H - 16f, PAGE_W, 16f, PINK_STRONG);
        fillRect(cb, 0, 0, PAGE_W, 16f, PINK_STRONG);

        // Count brands & labels
        Map<String, Integer> brandCounts = new LinkedHashMap<>();
        Map<String, Integer> labelCounts = new LinkedHashMap<>();
        for (Map<String, Object> p : catProducts) {
            String b = asString(p.get("brand_name")).trim();
            if (!b.isEmpty()) brandCounts.merge(b, 1, Integer::sum);
            for (String l : asStringList(p.get("labels"))) {
                labelCounts.merge(l, 1, Integer::sum);
            }
        }

        boolean hasIndex = !brandCounts.isEmpty() || !labelCounts.isEmpty();

        // Cover card
        float cardW = 450f;
        float cardH = hasIndex ? 240f : 310f;
        float cardX = (PAGE_W - cardW) / 2f;
        float cardY = hasIndex ? PAGE_H - 64f - cardH : (PAGE_H - cardH) / 2f;
        fillRoundRect(cb, cardX, cardY, cardW, cardH, 18f, Color.WHITE, PINK_BAR, 3f);

        Font fEyebrow = new Font(Font.HELVETICA, 12, Font.BOLD, PINK_STRONG);
        Font fTitle = new Font(Font.HELVETICA, 32, Font.BOLD, TEXT_DARK);
        Font fSub = new Font(Font.HELVETICA, 13, Font.NORMAL, TEXT_MUTED);

        drawTextBox(cb, "CATÁLOGO GLOSSY · CATEGORÍA", fEyebrow, cardX + 20, cardY + cardH - 56, cardW - 40, 24, Element.ALIGN_CENTER);
        fillRoundRect(cb, (PAGE_W - 110f) / 2f, cardY + cardH - 72, 110f, 3f, 1.5f, PINK_STRONG, null, 0);
        drawTextBox(cb, catName, fTitle, cardX + 24, cardY + 62, cardW - 48, cardH - 144, Element.ALIGN_CENTER);
        String countTxt = catProducts.size() + (catProducts.size() == 1 ? " producto disponible" : " productos disponibles");
        drawTextBox(cb, countTxt, fSub, cardX + 20, cardY + 22, cardW - 40, 26, Element.ALIGN_CENTER);

        // Brands & Labels clickable index card
        if (hasIndex) {
            float idxTop = cardY - 22f;
            float idxBottom = 56f;
            float idxH = idxTop - idxBottom;
            fillRoundRect(cb, cardX, idxBottom, cardW, idxH, 16f, Color.WHITE, PINK_BORDER, 2f);

            ColumnText ct = new ColumnText(cb);
            ct.setSimpleColumn(cardX + 24f, idxBottom + 20f, cardX + cardW - 24f, idxTop - 22f);

            Font fSec = new Font(Font.HELVETICA, 11, Font.BOLD, PINK_STRONG);
            Font fHint = new Font(Font.HELVETICA, 10, Font.ITALIC, TEXT_MUTED);
            Paragraph hint = new Paragraph("Toca una marca o etiqueta para ir directo:", fHint);
            hint.setSpacingAfter(12f);
            ct.addElement(hint);

            if (!brandCounts.isEmpty()) {
                Paragraph pSec = new Paragraph("MARCAS", fSec);
                pSec.setSpacingAfter(8f);
                ct.addElement(pSec);

                Paragraph pLinks = new Paragraph();
                pLinks.setLeading(26f);
                pLinks.setSpacingAfter(18f);
                Font fBrandLink = new Font(Font.HELVETICA, 12, Font.BOLD, Color.WHITE);
                brandCounts.entrySet().stream()
                        .sorted((a, b) -> {
                            int cmp = Integer.compare(b.getValue(), a.getValue());
                            return cmp != 0 ? cmp : a.getKey().compareToIgnoreCase(b.getKey());
                        })
                        .forEach(e -> {
                            Chunk ch = new Chunk("  " + e.getKey() + " (" + e.getValue() + ")  ", fBrandLink);
                            ch.setBackground(TEXT_DARK, 3f, 3f, 3f, 5f);
                            ch.setLocalGoto("brand-" + slugify(e.getKey()));
                            pLinks.add(ch);
                            pLinks.add(new Chunk("   "));
                        });
                ct.addElement(pLinks);
            }

            if (!labelCounts.isEmpty()) {
                Paragraph pSec = new Paragraph("ETIQUETAS", fSec);
                pSec.setSpacingAfter(8f);
                ct.addElement(pSec);

                Paragraph pLinks = new Paragraph();
                pLinks.setLeading(26f);
                Font fTagLink = new Font(Font.HELVETICA, 12, Font.BOLD, PINK_TEXT_DARK);
                labelCounts.entrySet().stream()
                        .sorted((a, b) -> {
                            int cmp = Integer.compare(b.getValue(), a.getValue());
                            return cmp != 0 ? cmp : a.getKey().compareToIgnoreCase(b.getKey());
                        })
                        .forEach(e -> {
                            Chunk ch = new Chunk("  " + e.getKey() + " (" + e.getValue() + ")  ", fTagLink);
                            ch.setBackground(BG_COVER_PINK, 3f, 3f, 3f, 5f);
                            ch.setLocalGoto("tag-" + slugify(e.getKey()));
                            pLinks.add(ch);
                            pLinks.add(new Chunk("   "));
                        });
                ct.addElement(pLinks);
            }

            ct.go();
        }

        Font fFooter = new Font(Font.HELVETICA, 12, Font.BOLD, PINK_STRONG);
        drawTextBox(cb, "Glossy.pe · " + catName, fFooter, 20, 22, PAGE_W - 40, 20, Element.ALIGN_CENTER);
    }

    private void drawProductPage(
            PdfWriter writer,
            String catName,
            Map<String, Object> product,
            List<Map<String, Object>> toneSlice,
            int partNum,
            int totalParts,
            List<String> destinations) throws Exception {

        PdfContentByte cb = writer.getDirectContent();
        fillRect(cb, 0, 0, PAGE_W, PAGE_H, BG_CREAM_PINK);
        fillRect(cb, 0, PAGE_H - 12f, PAGE_W, 12f, PINK_BAR);

        // Register invisible local destinations at top of page for index jumps
        if (!destinations.isEmpty()) {
            ColumnText destCt = new ColumnText(cb);
            destCt.setSimpleColumn(10f, PAGE_H - 30f, 50f, PAGE_H - 10f);
            Paragraph pDest = new Paragraph();
            for (String d : destinations) {
                Chunk c = new Chunk(" ");
                c.setLocalDestination(d);
                pDest.add(c);
            }
            destCt.addElement(pDest);
            destCt.go();
        }

        String name = asString(product.get("name"));
        String brand = asString(product.get("brand_name")).trim().toUpperCase(Locale.ROOT);
        List<String> labels = asStringList(product.get("labels"));
        String priceStr = formatPrice(asList(product.get("variants")));
        byte[] mainImgBytes = jpegCache.get(asString(product.get("main_image_url")));

        float headerBottomY;
        if (partNum == 1) {
            float imgSize = 204f;
            float imgX = 28f;
            float imgY = PAGE_H - 34f - imgSize;
            fillRoundRect(cb, imgX, imgY, imgSize, imgSize, 12f, Color.WHITE, PINK_BORDER, 2f);
            drawFittedImageOrPlaceholder(cb, mainImgBytes, imgX + 8f, imgY + 8f, imgSize - 16f, imgSize - 16f);

            float infoX = imgX + imgSize + 18f;
            float infoW = PAGE_W - infoX - 28f;
            float cursorY = PAGE_H - 40f;

            if (!brand.isEmpty() || totalParts > 1) {
                Font fBrand = new Font(Font.HELVETICA, 12, Font.BOLD, PINK_STRONG);
                String topMeta = brand + (totalParts > 1 ? (brand.isEmpty() ? "" : "  ·  ") + "Parte " + partNum + "/" + totalParts : "");
                drawTextBox(cb, topMeta, fBrand, infoX, cursorY - 20f, infoW, 20f, Element.ALIGN_LEFT);
                cursorY -= 24f;
            }

            Font fName = new Font(Font.HELVETICA, name.length() > 42 ? 17 : 20, Font.BOLD, TEXT_DARK);
            drawTextBox(cb, name, fName, infoX, cursorY - 82f, infoW, 82f, Element.ALIGN_LEFT);

            // Price pill
            float pillW = Math.min(165f, infoW);
            float pillH = 38f;
            float pillY = imgY + (labels.isEmpty() ? 32f : 44f);
            fillRoundRect(cb, infoX, pillY, pillW, pillH, 19f, PINK_STRONG, null, 0);
            Font fPrice = new Font(Font.HELVETICA, 18, Font.BOLD, Color.WHITE);
            drawTextBox(cb, priceStr, fPrice, infoX, pillY + 7f, pillW, 24f, Element.ALIGN_CENTER);

            if (!labels.isEmpty()) {
                String lblText = String.join("  ·  ", labels.subList(0, Math.min(4, labels.size())));
                float lblY = imgY + 6f;
                fillRoundRect(cb, infoX, lblY, infoW, 28f, 12f, BG_COVER_PINK, PINK_BAR, 1f);
                Font fLbl = new Font(Font.HELVETICA, 10, Font.BOLD, PINK_TEXT_DARK);
                drawTextBox(cb, lblText, fLbl, infoX + 6f, lblY + 5f, infoW - 12f, 18f, Element.ALIGN_CENTER);
            }

            headerBottomY = imgY - 14f;
        } else {
            // Compact continuation header for Part 2+
            float boxH = 74f;
            float boxY = PAGE_H - 30f - boxH;
            fillRoundRect(cb, 28f, boxY, PAGE_W - 56f, boxH, 12f, Color.WHITE, PINK_BORDER, 1.5f);
            drawFittedImageOrPlaceholder(cb, mainImgBytes, 36f, boxY + 7f, 60f, 60f);

            Font fBrand = new Font(Font.HELVETICA, 10, Font.BOLD, PINK_STRONG);
            String topMeta = (brand.isEmpty() ? "" : brand + "  ·  ") + "Parte " + partNum + " de " + totalParts;
            drawTextBox(cb, topMeta, fBrand, 106f, boxY + 48f, 270f, 16f, Element.ALIGN_LEFT);

            Font fName = new Font(Font.HELVETICA, 14, Font.BOLD, TEXT_DARK);
            drawTextBox(cb, name, fName, 106f, boxY + 10f, 270f, 38f, Element.ALIGN_LEFT);

            fillRoundRect(cb, PAGE_W - 148f, boxY + 20f, 110f, 34f, 17f, PINK_STRONG, null, 0);
            Font fPrice = new Font(Font.HELVETICA, 14, Font.BOLD, Color.WHITE);
            drawTextBox(cb, priceStr, fPrice, PAGE_W - 148f, boxY + 26f, 110f, 22f, Element.ALIGN_CENTER);

            headerBottomY = boxY - 12f;
        }

        // Divider + TONOS heading
        fillRect(cb, 28f, headerBottomY, PAGE_W - 56f, 2f, PINK_BORDER);
        Font fTones = new Font(Font.HELVETICA, 13, Font.BOLD, PINK_STRONG);
        String heading = totalParts > 1 ? "TONOS (" + partNum + "/" + totalParts + ")" : "TONOS";
        drawTextBox(cb, heading, fTones, 28f, headerBottomY - 26f, PAGE_W - 56f, 20f, Element.ALIGN_CENTER);

        // Tone cards grid (2x2 for <=4, 2x3 for 5-6)
        boolean twoByTwo = toneSlice.size() <= 4;
        int cols = 2;
        int rows = twoByTwo ? 2 : 3;
        float marginX = 28f;
        float gapX = 22f;
        float gapY = twoByTwo ? 18f : 12f;
        float gridTop = headerBottomY - 34f;
        float gridBottom = 46f;
        float availH = gridTop - gridBottom;
        float cardW = (PAGE_W - marginX * 2f - gapX) / cols;
        float cardH = Math.min(twoByTwo ? 280f : 196f, (availH - gapY * (rows - 1)) / rows);

        Font fToneName = new Font(Font.HELVETICA, twoByTwo ? 16 : 14, Font.BOLD, TEXT_DARK);
        Font fAgotado = new Font(Font.HELVETICA, 14, Font.BOLD, Color.WHITE);

        for (int i = 0; i < toneSlice.size(); i++) {
            Map<String, Object> v = toneSlice.get(i);
            int r = i / cols;
            int c = i % cols;
            float x = marginX + c * (cardW + gapX);
            float y = gridTop - (r + 1) * cardH - r * gapY;

            fillRoundRect(cb, x, y, cardW, cardH, 10f, Color.WHITE, PINK_BORDER, 1.5f);

            float imgPad = 8f;
            float labelH = 30f;
            float imgAreaW = cardW - imgPad * 2f;
            float imgAreaH = cardH - imgPad * 2f - labelH;
            float imgAreaY = y + labelH + imgPad;

            byte[] toneBytes = jpegCache.get(asString(v.get("image_url")));
            drawFittedImageOrPlaceholder(cb, toneBytes, x + imgPad, imgAreaY, imgAreaW, imgAreaH);

            if (Boolean.TRUE.equals(v.get("out_of_stock"))) {
                float bandW = imgAreaW * 0.84f;
                float bandH = 32f;
                float bandX = x + imgPad + (imgAreaW - bandW) / 2f;
                float bandY = imgAreaY + (imgAreaH - bandH) / 2f;

                cb.saveState();
                PdfGState gs = new PdfGState();
                gs.setFillOpacity(0.86f);
                cb.setGState(gs);
                fillRoundRect(cb, bandX, bandY, bandW, bandH, 6f, Color.BLACK, null, 0);
                cb.restoreState();

                drawTextBox(cb, "AGOTADO", fAgotado, bandX, bandY + 6f, bandW, 20f, Element.ALIGN_CENTER);
            }

            String toneName = asString(v.get("tone_name"));
            drawTextBox(cb, toneName, fToneName, x + 6f, y + 6f, cardW - 12f, 24f, Element.ALIGN_CENTER);
        }

        // Footer
        Font fFooter = new Font(Font.HELVETICA, 12, Font.BOLD, PINK_STRONG);
        drawTextBox(cb, "Glossy.pe · " + catName, fFooter, 20f, 16f, PAGE_W - 40f, 20f, Element.ALIGN_CENTER);
    }

    private void drawFittedImageOrPlaceholder(
            PdfContentByte cb, byte[] jpgBytes, float x, float y, float w, float h) {
        if (jpgBytes != null && jpgBytes.length > 0) {
            try {
                Image img = Image.getInstance(jpgBytes);
                img.scaleToFit(w, h);
                float ix = x + (w - img.getScaledWidth()) / 2f;
                float iy = y + (h - img.getScaledHeight()) / 2f;
                img.setAbsolutePosition(ix, iy);
                cb.addImage(img);
                return;
            } catch (Exception ignored) {
            }
        }
        fillRoundRect(cb, x, y, w, h, 8f, GRAY_PLACEHOLDER, GRAY_BORDER, 1.5f);
        Font fNo = new Font(Font.HELVETICA, 12, Font.BOLD, TEXT_MUTED);
        try {
            drawTextBox(cb, "SIN IMAGEN", fNo, x + 4f, y + (h - 20f) / 2f, w - 8f, 20f, Element.ALIGN_CENTER);
        } catch (Exception ignored) {
        }
    }

    private void fillRect(PdfContentByte cb, float x, float y, float w, float h, Color fill) {
        cb.saveState();
        cb.setColorFill(fill);
        cb.rectangle(x, y, w, h);
        cb.fill();
        cb.restoreState();
    }

    private void fillRoundRect(
            PdfContentByte cb, float x, float y, float w, float h, float r,
            Color fill, Color stroke, float strokeW) {
        cb.saveState();
        if (fill != null) {
            cb.setColorFill(fill);
            cb.roundRectangle(x, y, w, h, r);
            if (stroke != null && strokeW > 0) {
                cb.setColorStroke(stroke);
                cb.setLineWidth(strokeW);
                cb.fillStroke();
            } else {
                cb.fill();
            }
        } else if (stroke != null && strokeW > 0) {
            cb.setColorStroke(stroke);
            cb.setLineWidth(strokeW);
            cb.roundRectangle(x, y, w, h, r);
            cb.stroke();
        }
        cb.restoreState();
    }

    private void drawTextBox(
            PdfContentByte cb, String text, Font font,
            float x, float y, float w, float h, int align) throws Exception {
        ColumnText ct = new ColumnText(cb);
        ct.setSimpleColumn(x, y, x + w, y + h);
        Paragraph p = new Paragraph(text == null ? "" : text, font);
        p.setAlignment(align);
        p.setLeading(font.getSize() * 1.18f);
        ct.addElement(p);
        ct.go();
    }

    // ── Image Fetch & JPEG Compression ───────────────────────────────────────

    private void prefetchImages(Set<String> urls, JobProgress job) {
        List<String> toDownload = urls.stream()
                .filter(u -> u != null && !u.isBlank() && !jpegCache.containsKey(u))
                .toList();
        job.totalImages = toDownload.size();
        job.downloadedImages = 0;
        if (toDownload.isEmpty()) return;

        AtomicInteger done = new AtomicInteger(0);
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (String url : toDownload) {
                futures.add(pool.submit(() -> {
                    if (job.cancelRequested || Thread.currentThread().isInterrupted()) return;
                    try {
                        byte[] jpg = downloadAndCompressToJpeg(url);
                        if (jpg != null) jpegCache.put(url, jpg);
                    } finally {
                        int count = done.incrementAndGet();
                        job.downloadedImages = count;
                        if (!job.cancelRequested) {
                            job.phase = "Descargando imágenes (" + count + "/" + toDownload.size() + ")...";
                        }
                    }
                }));
            }
            for (Future<?> f : futures) {
                checkCancelled(job);
                try {
                    f.get(15, TimeUnit.SECONDS);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw new CancelledException();
                } catch (Exception ignored) {
                }
            }
        } finally {
            pool.shutdownNow();
        }
    }

    private byte[] downloadAndCompressToJpeg(String url) {
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(8))
                    .header("User-Agent", "GlossyCatalogBot/1.0")
                    .GET()
                    .build();
            HttpResponse<byte[]> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofByteArray());
            if (resp.statusCode() < 200 || resp.statusCode() >= 300 || resp.body() == null || resp.body().length == 0) {
                return null;
            }
            BufferedImage src = ImageIO.read(new ByteArrayInputStream(resp.body()));
            if (src == null) return null;

            int maxSide = 440;
            int w = src.getWidth();
            int h = src.getHeight();
            double scale = Math.min(1.0, (double) maxSide / Math.max(w, h));
            int nw = Math.max(1, (int) Math.round(w * scale));
            int nh = Math.max(1, (int) Math.round(h * scale));

            BufferedImage rgb = new BufferedImage(nw, nh, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = rgb.createGraphics();
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, nw, nh);
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.drawImage(src, 0, 0, nw, nh, null);
            g.dispose();

            ByteArrayOutputStream out = new ByteArrayOutputStream();
            Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName("jpeg");
            if (!writers.hasNext()) return null;
            ImageWriter writer = writers.next();
            try (MemoryCacheImageOutputStream ios = new MemoryCacheImageOutputStream(out)) {
                writer.setOutput(ios);
                ImageWriteParam param = writer.getDefaultWriteParam();
                if (param.canWriteCompressed()) {
                    param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                    param.setCompressionQuality(0.78f);
                }
                writer.write(null, new IIOImage(rgb, null, null), param);
            } finally {
                writer.dispose();
            }
            return out.toByteArray();
        } catch (Exception e) {
            return null;
        }
    }

    private byte[] readClasspathBytes(String path) {
        try {
            ClassPathResource res = new ClassPathResource(path);
            if (!res.exists()) return null;
            try (InputStream in = res.getInputStream()) {
                return in.readAllBytes();
            }
        } catch (Exception e) {
            return null;
        }
    }

    // ── Simple Visual Folder HTML (ONLY category image + name + count + size) ─

    private String buildSimpleFolderHtml(String env, List<Map<String, Object>> categories, String updatedAt) {
        StringBuilder cards = new StringBuilder();
        for (Map<String, Object> c : categories) {
            String name = escHtml(asString(c.get("name")));
            String filename = escHtml(asString(c.get("filename")));
            String img = asString(c.get("image"));
            int count = c.get("products_count") instanceof Number n ? n.intValue() : 0;
            String sizeStr = c.get("pdf_size_mb") != null ? c.get("pdf_size_mb") + " MB" : "PDF";

            String mediaHtml = !img.isEmpty()
                    ? "<img src=\"" + escHtml(img) + "\" alt=\"" + name + "\" loading=\"lazy\" />"
                    : "<div class=\"no-thumb\">✨</div>";

            cards.append("""
                    <a class="card" href="%s?v=%s" target="_blank" rel="noopener">
                      <div class="thumb">
                        %s
                        <span class="size-badge">%s</span>
                      </div>
                      <div class="card-body">
                        <h2>%s</h2>
                        <p class="count">%d %s</p>
                        <div class="cta">Ver catálogo PDF →</div>
                      </div>
                    </a>
                    """.formatted(
                    filename, escHtml(updatedAt), mediaHtml, escHtml(sizeStr),
                    name, count, count == 1 ? "producto" : "productos"
            ));
        }

        String devBadge = !"prod".equals(env) ? "<span class=\"dev-badge\">DESARROLLO</span>" : "";
        String template = """
                <!DOCTYPE html>
                <html lang="es">
                <head>
                <meta charset="utf-8" />
                <meta name="viewport" content="width=device-width, initial-scale=1" />
                <title>Catálogo Glossy</title>
                <style>
                  * { box-sizing: border-box; }
                  body {
                    margin: 0; background: #FFF8FA; color: #222;
                    font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, Helvetica, Arial, sans-serif;
                  }
                  .wrap { max-width: 960px; margin: 0 auto; padding: 28px 16px 56px; }
                  header { text-align: center; margin-bottom: 28px; }
                  .eyebrow { font-size: 12px; font-weight: 800; letter-spacing: 0.16em; color: #F14C8F; text-transform: uppercase; }
                  h1 { margin: 6px 0 6px; font-size: 32px; font-weight: 900; color: #1F2937; }
                  .sub { margin: 0; font-size: 14px; color: #6B7280; }
                  .dev-badge { display: inline-block; margin-left: 8px; background: #F59E0B; color: #fff; font-size: 11px; padding: 3px 8px; border-radius: 999px; vertical-align: middle; }
                  .grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(260px, 1fr)); gap: 18px; }
                  .card {
                    display: flex; flex-direction: column; overflow: hidden;
                    background: #fff; border: 2px solid #FFDDE4; border-radius: 20px;
                    text-decoration: none; color: inherit; transition: transform .15s, box-shadow .15s, border-color .15s;
                  }
                  .card:hover { transform: translateY(-3px); border-color: #F14C8F; box-shadow: 0 10px 24px rgba(241,76,143,.14); }
                  .thumb {
                    position: relative; width: 100%; aspect-ratio: 16 / 10;
                    background: #FFF0F5; overflow: hidden; display: flex; align-items: center; justify-content: center;
                  }
                  .thumb img { width: 100%; height: 100%; object-fit: cover; display: block; }
                  .no-thumb { font-size: 36px; opacity: 0.45; }
                  .size-badge {
                    position: absolute; right: 10px; top: 10px;
                    font-size: 11px; font-weight: 700; background: rgba(255,255,255,0.92); color: #374151;
                    padding: 4px 10px; border-radius: 999px; box-shadow: 0 2px 6px rgba(0,0,0,.08);
                  }
                  .card-body { padding: 16px 18px 18px; display: flex; flex-direction: column; gap: 4px; flex: 1; }
                  .card h2 { margin: 0; font-size: 18px; font-weight: 800; color: #111827; }
                  .count { margin: 0; font-size: 13px; color: #6B7280; }
                  .cta { margin-top: auto; padding-top: 10px; font-size: 13px; font-weight: 800; color: #F14C8F; }
                  footer { text-align: center; margin-top: 34px; font-size: 12px; color: #9CA3AF; }
                </style>
                </head>
                <body>
                <div class="wrap">
                  <header>
                    <div class="eyebrow">Glossy.pe · Catálogo Oficial {{DEV_BADGE}}</div>
                    <h1>Catálogo por Categorías</h1>
                    <p class="sub">Elige una categoría para abrir su catálogo PDF</p>
                  </header>
                  <div class="grid">{{CARDS}}</div>
                  <footer>Actualizado: {{UPDATED_AT}} · Glossy.pe</footer>
                </div>
                </body>
                </html>
                """;
        return template
                .replace("{{DEV_BADGE}}", devBadge)
                .replace("{{CARDS}}", cards.toString())
                .replace("{{UPDATED_AT}}", escHtml(updatedAt));
    }

    // ── Helpers & Diff Computation ───────────────────────────────────────────

    private DiffResult computeDiff(List<Map<String, Object>> products, Map<String, Object> state, String prefix) {
        Map<String, List<Map<String, Object>>> byCat = new LinkedHashMap<>();
        for (Map<String, Object> p : products) {
            byCat.computeIfAbsent(asString(p.get("category_name")), k -> new ArrayList<>()).add(p);
        }

        Map<String, Object> prevCats = asMap(state.get("categories"));
        Map<String, Object> prevProds = asMap(state.get("products"));
        Map<String, Map<String, Object>> currProds = new LinkedHashMap<>();
        List<Map<String, Object>> missingImages = new ArrayList<>();

        for (Map<String, Object> p : products) {
            currProds.put(String.valueOf(p.get("id")), p);
            for (Map<String, Object> v : asList(p.get("variants"))) {
                if (asString(v.get("image_url")).isEmpty()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("product_id", p.get("id"));
                    m.put("product_name", p.get("name"));
                    m.put("category_name", p.get("category_name"));
                    m.put("variant_id", v.get("id"));
                    m.put("tone_name", v.get("tone_name"));
                    missingImages.add(m);
                }
            }
        }

        List<Map<String, Object>> toAdd = new ArrayList<>();
        List<Map<String, Object>> toUpdate = new ArrayList<>();
        List<Map<String, Object>> toRemove = new ArrayList<>();

        for (Map.Entry<String, Map<String, Object>> e : currProds.entrySet()) {
            String pid = e.getKey();
            Map<String, Object> p = e.getValue();
            String fp = productFingerprint(p);
            Map<String, Object> prev = asMap(prevProds.get(pid));
            if (prev.isEmpty()) {
                toAdd.add(Map.of("id", p.get("id"), "name", asString(p.get("name")), "category_name", asString(p.get("category_name"))));
            } else if (!fp.equals(prev.get("fingerprint"))) {
                toUpdate.add(Map.of("id", p.get("id"), "name", asString(p.get("name")), "category_name", asString(p.get("category_name"))));
            }
        }
        for (Map.Entry<String, Object> e : prevProds.entrySet()) {
            if (!currProds.containsKey(e.getKey())) {
                Map<String, Object> prev = asMap(e.getValue());
                toRemove.add(Map.of("id", Long.parseLong(e.getKey()), "name", asString(prev.get("name")), "category_name", asString(prev.get("category_name"))));
            }
        }

        List<Map<String, Object>> categoriesStatus = new ArrayList<>();
        List<String> dirtySlugs = new ArrayList<>();

        for (Map.Entry<String, List<Map<String, Object>>> e : byCat.entrySet()) {
            String catName = e.getKey();
            List<Map<String, Object>> catProducts = e.getValue();
            String slug = slugify(catName);
            String filename = slug + ".pdf";
            String catFp = categoryFingerprint(catProducts);
            Map<String, Object> prevCat = asMap(prevCats.get(slug));
            boolean needsUpdate = prevCat.isEmpty() || !catFp.equals(prevCat.get("fingerprint"));
            if (needsUpdate) dirtySlugs.add(slug);

            Set<String> brands = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
            Set<String> labels = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
            for (Map<String, Object> p : catProducts) {
                String b = asString(p.get("brand_name")).trim();
                if (!b.isEmpty()) brands.add(b);
                labels.addAll(asStringList(p.get("labels")));
            }

            Map<String, Object> cs = new LinkedHashMap<>();
            cs.put("slug", slug);
            cs.put("name", catName);
            cs.put("image", catProducts.isEmpty() ? null : catProducts.get(0).get("category_image"));
            cs.put("filename", filename);
            cs.put("public_url", publicBase() + "/" + prefix + "/" + filename);
            cs.put("products_count", catProducts.size());
            cs.put("brands", new ArrayList<>(brands));
            cs.put("labels", new ArrayList<>(labels));
            cs.put("pages", prevCat.get("pages"));
            cs.put("pdf_size_mb", prevCat.get("pdf_size_mb"));
            cs.put("needs_update", needsUpdate);
            cs.put("fingerprint", catFp);
            categoriesStatus.add(cs);
        }

        return new DiffResult(byCat, categoriesStatus, dirtySlugs, toAdd, toUpdate, toRemove, missingImages);
    }

    private String productFingerprint(Map<String, Object> p) {
        try {
            Map<String, Object> canonical = new TreeMap<>();
            canonical.put("name", asString(p.get("name")).trim());
            canonical.put("category_name", asString(p.get("category_name")));
            canonical.put("brand_name", asString(p.get("brand_name")));
            canonical.put("main_image_url", asString(p.get("main_image_url")));
            List<String> lbls = new ArrayList<>(asStringList(p.get("labels")));
            Collections.sort(lbls);
            canonical.put("labels", lbls);
            List<Map<String, Object>> vars = new ArrayList<>();
            for (Map<String, Object> v : asList(p.get("variants"))) {
                Map<String, Object> cv = new TreeMap<>();
                cv.put("id", v.get("id"));
                cv.put("tone_name", asString(v.get("tone_name")));
                cv.put("price", v.get("price") != null ? new BigDecimal(v.get("price").toString()).stripTrailingZeros().toPlainString() : "");
                cv.put("out_of_stock", Boolean.TRUE.equals(v.get("out_of_stock")));
                cv.put("image_url", asString(v.get("image_url")));
                vars.add(cv);
            }
            canonical.put("variants", vars);
            return sha1(objectMapper.writeValueAsString(canonical));
        } catch (Exception e) {
            return "";
        }
    }

    private String categoryFingerprint(List<Map<String, Object>> catProducts) {
        try {
            StringBuilder sb = new StringBuilder();
            if (!catProducts.isEmpty()) sb.append(asString(catProducts.get(0).get("category_image"))).append("|");
            for (Map<String, Object> p : catProducts) {
                sb.append(p.get("id")).append(":").append(productFingerprint(p)).append(";");
            }
            return sha1(sb.toString());
        } catch (Exception e) {
            return "";
        }
    }

    private String sha1(String input) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-1");
        byte[] digest = md.digest(input.getBytes(StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        for (byte b : digest) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    private String slugify(String text) {
        if (text == null) return "otros";
        String norm = Normalizer.normalize(text, Normalizer.Form.NFKD).replaceAll("\\p{M}", "");
        String slug = norm.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
        return slug.isEmpty() ? "otros" : slug;
    }

    private String formatPrice(List<Map<String, Object>> variants) {
        TreeSet<BigDecimal> prices = new TreeSet<>();
        for (Map<String, Object> v : variants) {
            if (v.get("price") != null) {
                try {
                    prices.add(new BigDecimal(v.get("price").toString()));
                } catch (Exception ignored) {
                }
            }
        }
        if (prices.isEmpty()) return "S/. ---";
        BigDecimal lo = prices.first();
        BigDecimal hi = prices.last();
        if (lo.compareTo(hi) == 0) return String.format(Locale.US, "S/. %.2f", lo);
        return String.format(Locale.US, "S/. %.2f - %.2f", lo, hi);
    }

    private <T> List<List<T>> chunkList(List<T> items, int size) {
        if (items == null || items.isEmpty()) return List.of(List.of());
        List<List<T>> out = new ArrayList<>();
        for (int i = 0; i < items.size(); i += size) {
            out.add(items.subList(i, Math.min(items.size(), i + size)));
        }
        return out;
    }

    private String escHtml(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    private String asString(Object o) {
        return o == null ? "" : String.valueOf(o);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> asMap(Object o) {
        return o instanceof Map<?, ?> m ? (Map<String, Object>) m : Collections.emptyMap();
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> asList(Object o) {
        return o instanceof List<?> l ? (List<Map<String, Object>>) l : Collections.emptyList();
    }

    private List<String> asStringList(Object o) {
        if (!(o instanceof List<?> l)) return List.of();
        List<String> out = new ArrayList<>();
        for (Object item : l) {
            if (item != null && !item.toString().isBlank()) out.add(item.toString());
        }
        return out;
    }

    private record PdfRenderResult(byte[] pdfBytes, int pageCount) {}

    private record DiffResult(
            Map<String, List<Map<String, Object>>> byCategory,
            List<Map<String, Object>> categoriesStatus,
            List<String> dirtySlugs,
            List<Map<String, Object>> toAdd,
            List<Map<String, Object>> toUpdate,
            List<Map<String, Object>> toRemove,
            List<Map<String, Object>> missingImages
    ) {}
}
