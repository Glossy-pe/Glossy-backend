package com.example.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Component;

/**
 * One-time idempotent backfill: for any active category without an image,
 * assigns the first image (preferring main_image) of the first available product
 * in that category. Never overwrites categories that already have an image.
 */
@Component
public class CategoryImageInitializer implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(CategoryImageInitializer.class);

    private final DatabaseClient database;

    public CategoryImageInitializer(DatabaseClient database) {
        this.database = database;
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            Long updated = database.sql("""
                    UPDATE category c
                    SET image = first_img.url
                    FROM (
                        SELECT
                            cat.id AS category_id,
                            COALESCE(
                                (
                                    SELECT pi.url
                                    FROM product p
                                    JOIN product_image pi ON pi.product_id = p.id
                                    WHERE p.category_id = cat.id
                                      AND COALESCE(p.deleted, false) = false
                                      AND p.active = true
                                      AND COALESCE(pi.resource_type, 'image') = 'image'
                                      AND pi.url IS NOT NULL AND TRIM(pi.url) <> ''
                                      AND EXISTS (
                                          SELECT 1 FROM product_variant pv
                                          WHERE pv.product_id = p.id
                                            AND COALESCE(pv.deleted, false) = false
                                            AND pv.active = true
                                            AND pv.stock > 0
                                      )
                                    ORDER BY p.id ASC, COALESCE(pi.main_image, false) DESC, COALESCE(pi.position, 999) ASC, pi.id ASC
                                    LIMIT 1
                                ),
                                (
                                    SELECT pvi.url
                                    FROM product p
                                    JOIN product_variant pv ON pv.product_id = p.id
                                    JOIN product_variant_image pvi ON pvi.product_variant_id = pv.id
                                    WHERE p.category_id = cat.id
                                      AND COALESCE(p.deleted, false) = false
                                      AND p.active = true
                                      AND COALESCE(pv.deleted, false) = false
                                      AND pv.active = true
                                      AND pv.stock > 0
                                      AND COALESCE(pvi.deleted, false) = false
                                      AND COALESCE(pvi.resource_type, 'image') = 'image'
                                      AND pvi.url IS NOT NULL AND TRIM(pvi.url) <> ''
                                    ORDER BY p.id ASC, COALESCE(pv.position, 999) ASC, pv.id ASC, COALESCE(pvi.main_image, false) DESC, pvi.id ASC
                                    LIMIT 1
                                )
                            ) AS url
                        FROM category cat
                        WHERE COALESCE(cat.deleted, false) = false
                          AND (cat.image IS NULL OR TRIM(cat.image) = '')
                    ) first_img
                    WHERE c.id = first_img.category_id
                      AND first_img.url IS NOT NULL
                      AND TRIM(first_img.url) <> ''
                    """)
                    .fetch()
                    .rowsUpdated()
                    .block();
            if (updated != null && updated > 0) {
                log.info("CategoryImageInitializer asignó imagen por defecto a {} categoría(s) sin imagen.", updated);
            }
        } catch (Exception e) {
            log.warn("CategoryImageInitializer no pudo completar el backfill de imágenes de categoría: {}", e.getMessage());
        }
    }
}
