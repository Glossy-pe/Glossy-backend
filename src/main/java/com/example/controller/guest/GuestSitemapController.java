package com.example.controller.guest;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import java.text.Normalizer;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Locale;

@RestController
@RequestMapping("/guest")
public class GuestSitemapController {

    private final DatabaseClient databaseClient;
    private final String siteUrl;

    public GuestSitemapController(
            DatabaseClient databaseClient,
            @Value("${app.public-site-url:https://glossy.mimarca.pe}") String siteUrl) {
        this.databaseClient = databaseClient;
        this.siteUrl = siteUrl.endsWith("/") ? siteUrl.substring(0, siteUrl.length() - 1) : siteUrl;
    }

    @GetMapping(value = "/sitemap.xml", produces = MediaType.APPLICATION_XML_VALUE)
    public Mono<String> getSitemap() {
        String sql = """
                SELECT p.id, p.name, COALESCE(p.updated_at, p.created_at) AS last_mod
                FROM product p
                WHERE p.active = true
                  AND COALESCE(p.deleted, false) = false
                  AND EXISTS (
                      SELECT 1 FROM product_variant pv
                      WHERE pv.product_id = p.id AND pv.stock > 0 AND COALESCE(pv.deleted, false) = false
                  )
                ORDER BY p.id DESC
                """;

        return databaseClient.sql(sql)
                .map((row, meta) -> new ProductUrlRow(
                        row.get("id", Long.class),
                        row.get("name", String.class),
                        row.get("last_mod", LocalDateTime.class)))
                .all()
                .collectList()
                .map(rows -> {
                    String today = LocalDate.now().toString();
                    StringBuilder xml = new StringBuilder();
                    xml.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
                    xml.append("<urlset xmlns=\"http://www.sitemaps.org/schemas/sitemap/0.9\">\n");

                    appendUrl(xml, siteUrl + "/guest/products", today, "daily", "1.0");
                    appendUrl(xml, siteUrl + "/wholesaler/products", today, "daily", "0.8");
                    appendUrl(xml, siteUrl + "/tracking-agencies", today, "monthly", "0.5");
                    appendUrl(xml, siteUrl + "/makeup-test", today, "monthly", "0.6");

                    for (ProductUrlRow r : rows) {
                        String slug = toSlug(r.name(), r.id());
                        String lastMod = r.lastMod() != null ? r.lastMod().toLocalDate().toString() : today;
                        appendUrl(xml, siteUrl + "/guest/products/" + slug, lastMod, "weekly", "0.9");
                    }

                    xml.append("</urlset>");
                    return xml.toString();
                });
    }

    private void appendUrl(StringBuilder xml, String loc, String lastMod, String changeFreq, String priority) {
        xml.append("  <url>\n");
        xml.append("    <loc>").append(loc).append("</loc>\n");
        xml.append("    <lastmod>").append(lastMod).append("</lastmod>\n");
        xml.append("    <changefreq>").append(changeFreq).append("</changefreq>\n");
        xml.append("    <priority>").append(priority).append("</priority>\n");
        xml.append("  </url>\n");
    }

    private String toSlug(String name, Long id) {
        if (name == null || name.isBlank()) return String.valueOf(id);
        String normalized = Normalizer.normalize(name, Normalizer.Form.NFD)
                .replaceAll("\\p{InCombiningDiacriticalMarks}+", "")
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-")
                .replaceAll("^-+|-+$", "");
        return normalized.isEmpty() ? String.valueOf(id) : normalized + "-" + id;
    }

    private record ProductUrlRow(Long id, String name, LocalDateTime lastMod) {}
}
