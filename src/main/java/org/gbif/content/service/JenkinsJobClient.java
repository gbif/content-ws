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
package org.gbif.content.service;

import org.gbif.content.config.SynchronizationProperties;

import java.io.IOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;

/**
 * Utility class that wraps the connection and interaction against  a Jenkins job.
 */
@Component
public class JenkinsJobClient {

  private static final Logger LOG = LoggerFactory.getLogger(JenkinsJobClient.class);

  public static final String TOKEN_PARAM = "token";
  public static final String ENV_PARAM = "environment";
  public static final String CMD_PARAM = "command";
  public static final String REPOSITORY_PARAM = "repository";
  public static final String VERSION_PARAM = "version";
  public static final String CLASSIFIER_PARAM = "classifier";

  private final SynchronizationProperties syncProperties;

  /**
   * @param syncProperties url to the Jenkins job
   */
  public JenkinsJobClient(SynchronizationProperties syncProperties) {
    this.syncProperties = syncProperties;
  }

  /**
   * Executes the Jenkins Job. The caller must make sure the environment is configured.
   */
  public ResponseEntity<?> execute(String environment) {
    HttpURLConnection connection = null;
    try {
      byte[] body = buildJobParameters(environment).getBytes(StandardCharsets.UTF_8);
      // Parameters, including the token, go in the POST body so they don't end up in access logs
      connection =
          (HttpURLConnection) URI.create(syncProperties.getJenkinsJobUrl()).toURL().openConnection();
      connection.setRequestMethod("POST");
      connection.setConnectTimeout(syncProperties.getJenkinsTimeoutMs());
      connection.setReadTimeout(syncProperties.getJenkinsTimeoutMs());
      connection.setInstanceFollowRedirects(false);
      connection.setDoOutput(true);
      connection.setRequestProperty(
          HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_FORM_URLENCODED_VALUE);
      try (OutputStream out = connection.getOutputStream()) {
        out.write(body);
      }

      int responseCode = connection.getResponseCode();
      HttpStatus jenkinsJobStatus = HttpStatus.resolve(responseCode);
      if (jenkinsJobStatus != null
          && (jenkinsJobStatus.is1xxInformational() || jenkinsJobStatus.is2xxSuccessful())) {
        return ResponseEntity.status(HttpStatus.ACCEPTED)
            .header(
                HttpHeaders.LOCATION,
                Optional.ofNullable(connection.getHeaderField(HttpHeaders.LOCATION)).orElse(""))
            .build();
      }
      LOG.error("Jenkins sync job for environment {} returned HTTP {}", environment, responseCode);
      return ResponseEntity.status(HttpStatus.BAD_GATEWAY).build();
    } catch (IOException | RuntimeException ex) {
      LOG.error("Error triggering the Jenkins sync job for environment {}", environment, ex);
      return ResponseEntity.status(HttpStatus.BAD_GATEWAY).build();
    } finally {
      Optional.ofNullable(connection).ifPresent(HttpURLConnection::disconnect);
    }
  }

  /**
   * Builds the form-encoded parameters of the Jenkins job.
   */
  public String buildJobParameters(String environment) {
    SynchronizationProperties.EnvironmentConfig envConfig =
        syncProperties.getEnvironments().get(environment);
    if (envConfig == null) {
      throw new IllegalArgumentException("Unknown environment " + environment);
    }
    Map<String, String> params = new LinkedHashMap<>();
    params.put(TOKEN_PARAM, syncProperties.getToken());
    params.put(CMD_PARAM, syncProperties.getCommand());
    params.put(REPOSITORY_PARAM, envConfig.getRepository());
    params.put(ENV_PARAM, environment);
    params.put(CLASSIFIER_PARAM, syncProperties.getClassifier());
    params.put(VERSION_PARAM, syncProperties.getVersion());
    return params.entrySet().stream()
        .filter(e -> e.getValue() != null)
        .map(
            e ->
                URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8)
                    + '='
                    + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
        .collect(Collectors.joining("&"));
  }
}
