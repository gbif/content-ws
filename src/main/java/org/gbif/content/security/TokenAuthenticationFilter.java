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
package org.gbif.content.security;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Authenticates requests that carry a known static bearer token and grants the role bound to it.
 *
 * <p>This filter only authenticates: which paths need which role is decided by the Spring Security
 * authorization rules, so matching uses the same decoded path as Spring MVC. It is deliberately not
 * a Spring bean, so it isn't registered a second time as a plain servlet filter.
 */
@SuppressWarnings("NullableProblems")
public class TokenAuthenticationFilter extends OncePerRequestFilter {

  private static final String BEARER_PREFIX = "Bearer ";

  /** Token bytes mapped to the role they grant. */
  private final List<Map.Entry<byte[], String>> tokenRoles = new ArrayList<>();

  /**
   * @param tokenRoles map of token to the role (without the ROLE_ prefix) it grants; blank tokens
   *     are ignored
   */
  public TokenAuthenticationFilter(Map<String, String> tokenRoles) {
    tokenRoles.forEach(
        (token, role) -> {
          if (token != null && !token.isBlank()) {
            this.tokenRoles.add(Map.entry(token.getBytes(StandardCharsets.UTF_8), role));
          }
        });
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
      throws ServletException, IOException {
    extractToken(request)
        .flatMap(this::findRole)
        .ifPresent(
            role ->
                SecurityContextHolder.getContext()
                    .setAuthentication(
                        new UsernamePasswordAuthenticationToken(
                            role.toLowerCase(),
                            null,
                            List.of(new SimpleGrantedAuthority("ROLE_" + role)))));
    filterChain.doFilter(request, response);
  }

  private static Optional<byte[]> extractToken(HttpServletRequest request) {
    String header = request.getHeader(HttpHeaders.AUTHORIZATION);
    if (header != null && header.startsWith(BEARER_PREFIX)) {
      return Optional.of(
          header.substring(BEARER_PREFIX.length()).trim().getBytes(StandardCharsets.UTF_8));
    }
    return Optional.empty();
  }

  /** Constant-time comparison against every configured token. */
  private Optional<String> findRole(byte[] requestToken) {
    String found = null;
    for (Map.Entry<byte[], String> entry : tokenRoles) {
      if (MessageDigest.isEqual(entry.getKey(), requestToken)) {
        found = entry.getValue();
      }
    }
    return Optional.ofNullable(found);
  }
}
