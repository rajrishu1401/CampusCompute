package com.campuscompute.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * CORS configuration to allow frontend to access backend APIs
 */
@Configuration
public class CorsConfig implements WebMvcConfigurer {

    @Value("${app.frontend-url:http://localhost:5173}")
    private String frontendUrl;

    @Value("${cors.allowed-origins:}")
    private String extraAllowedOrigins;

    private String[] buildAllowedOriginPatterns() {
        List<String> origins = new ArrayList<>(List.of(
                "http://localhost:5173",      // Vite dev server
                "http://127.0.0.1:5173",      // Vite dev server (IP)
                "http://localhost:3000",      // React dev server
                "http://127.0.0.1:3000",
                "http://localhost:5174",      // Alternate Vite port
                "http://127.0.0.1:5174",
                "https://campuscompute.upes.ac.in",  // Production domain
                "https://*.vercel.app"        // Vercel deployments & previews
        ));

        if (frontendUrl != null && !frontendUrl.isBlank()) {
            origins.add(frontendUrl.trim().replaceAll("/+$", ""));
        }

        if (extraAllowedOrigins != null && !extraAllowedOrigins.isBlank()) {
            Arrays.stream(extraAllowedOrigins.split(","))
                    .map(String::trim)
                    .map(s -> s.replaceAll("/+$", ""))
                    .filter(s -> !s.isEmpty())
                    .forEach(origins::add);
        }

        return origins.toArray(new String[0]);
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        String[] originPatterns = buildAllowedOriginPatterns();

        registry.addMapping("/api/**")
                .allowedOriginPatterns(originPatterns)
                .allowedMethods("GET", "POST", "PUT", "DELETE", "PATCH", "OPTIONS")
                .allowedHeaders("*")
                .allowCredentials(true)
                .maxAge(3600);

        // Allow WebSocket connections
        registry.addMapping("/ws/**")
                .allowedOriginPatterns(originPatterns)
                .allowedMethods("GET", "POST")
                .allowedHeaders("*")
                .allowCredentials(true);
    }
}
