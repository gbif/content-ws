/*
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.gbif.content.config;

import org.gbif.content.security.TokenAuthenticationFilter;
import org.gbif.content.utils.Paths;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

/**
 * Web security: the sync webhook needs the webhook token and, when a preview token is configured,
 * the Contentful preview endpoint needs the preview token. Everything else is public and read-only.
 */
@Configuration
@EnableWebSecurity
public class SecurityConfiguration {

  private static final Logger LOG = LoggerFactory.getLogger(SecurityConfiguration.class);

  public static final String SYNC_ROLE = "SYNC";
  public static final String PREVIEW_ROLE = "PREVIEW";

  /** Tokens shorter than this are rejected at startup. */
  static final int MIN_TOKEN_LENGTH = 16;

  @Bean
  public SecurityFilterChain filterChain(
      HttpSecurity http, SynchronizationProperties syncProperties, ContentWsProperties properties)
      throws Exception {
    String webhookToken = resolveWebhookToken(syncProperties);
    String previewToken = properties.getPreviewToken();
    boolean previewProtected = previewToken != null && !previewToken.isBlank();

    Map<String, String> tokenRoles = new HashMap<>();
    tokenRoles.put(webhookToken, SYNC_ROLE);
    if (previewProtected) {
      requireStrongToken("content.previewToken", previewToken);
      if (previewToken.equals(webhookToken)) {
        throw new IllegalStateException(
            "content.previewToken must differ from the synchronization webhook token");
      }
      tokenRoles.put(previewToken, PREVIEW_ROLE);
    } else {
      LOG.warn(
          "content.previewToken is not set: {} is publicly accessible and exposes draft content",
          Paths.PREVIEW_PATH_PATTERN);
    }

    http.httpBasic(AbstractHttpConfigurer::disable)
        .formLogin(AbstractHttpConfigurer::disable)
        .logout(AbstractHttpConfigurer::disable)
        .csrf(AbstractHttpConfigurer::disable)
        .cors(cors -> cors.configurationSource(corsConfigurationSource()))
        .sessionManagement(
            session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .addFilterBefore(
            new TokenAuthenticationFilter(tokenRoles), AnonymousAuthenticationFilter.class)
        .exceptionHandling(
            ex -> ex.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
        .authorizeHttpRequests(
            auth -> {
              // Matched on the decoded path, the same way Spring MVC routes the request.
              auth.requestMatchers(Paths.SYNC_RESOURCE_PATH, Paths.SYNC_RESOURCE_PATH + "/**")
                  .hasRole(SYNC_ROLE);
              if (previewProtected) {
                auth.requestMatchers(Paths.PREVIEW_PATH_PATTERN).hasRole(PREVIEW_ROLE);
              }
              auth.anyRequest().permitAll();
            });

    return http.build();
  }

  /**
   * The webhook token authenticates Contentful. It should differ from the Jenkins job token, which
   * is sent to Jenkins; the Jenkins token is only used as a fallback for existing deployments.
   */
  static String resolveWebhookToken(SynchronizationProperties syncProperties) {
    String webhookToken = syncProperties.getWebhookToken();
    if (webhookToken == null || webhookToken.isBlank()) {
      LOG.warn(
          "content.synchronization.webhookToken is not set, falling back to the Jenkins token "
              + "content.synchronization.token. Configure a separate webhook token.");
      webhookToken = syncProperties.getToken();
    }
    requireStrongToken("content.synchronization.webhookToken", webhookToken);
    return webhookToken;
  }

  private static void requireStrongToken(String name, String token) {
    if (token == null || token.isBlank()) {
      throw new IllegalStateException(name + " must be configured");
    }
    if (token.length() < MIN_TOKEN_LENGTH) {
      throw new IllegalStateException(
          name + " must be at least " + MIN_TOKEN_LENGTH + " characters long");
    }
  }

  @Bean
  CorsConfigurationSource corsConfigurationSource() {
    // CorsFilter only applies this if the origin header is present in the request.
    // Browsers only need to read the public feeds; the webhook is called server to server.
    CorsConfiguration configuration = new CorsConfiguration();
    configuration.setAllowedHeaders(List.of("content-type"));
    configuration.setAllowedOrigins(List.of("*"));
    configuration.setAllowedMethods(List.of("HEAD", "GET", "OPTIONS"));
    UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
    source.registerCorsConfiguration("/**", configuration);
    return source;
  }
}
