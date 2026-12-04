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
package org.gbif.content.resource;

import org.gbif.content.config.ContentWsConfiguration;
import org.gbif.content.config.ContentWsProperties;
import org.gbif.content.crawl.conf.ContentCrawlConfiguration;
import org.gbif.content.crawl.es.ElasticSearchUtils;
import org.gbif.content.service.JenkinsJobClient;
import org.gbif.content.service.WebHookRequest;
import org.gbif.content.service.WebHookRequest.Topic;
import org.gbif.content.utils.Paths;

import java.io.IOException;
import java.util.Collections;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import jakarta.servlet.http.HttpServletRequest;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch.core.DeleteResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Resource class that provides RSS and iCal feeds for events and news.
 */
@RestController
@RequestMapping(path = Paths.SYNC_RESOURCE_PATH, produces = MediaType.APPLICATION_JSON_VALUE)
public class SyncResource {

  private static final Logger LOG = LoggerFactory.getLogger(SyncResource.class);

  public static final String CONTENTFUL_CONTENT_TYPE =
      "application/vnd.contentful.management.v1+json";
  private final JenkinsJobClient jenkinsJobClient;
  private final Map<String, ElasticsearchClient> esClients;

  /** Indices the webhook may delete from: one per crawled Contentful content type. */
  private final Set<String> allowedIndices;

  /**
   * Full constructor: requires the configuration object and an ElasticSearch client.
   */
  public SyncResource(
      JenkinsJobClient jenkinsJobClient,
      ElasticsearchClient searchIndex,
      ContentWsProperties properties,
      ContentCrawlConfiguration.Contentful contentfulConfiguration) {
    this.jenkinsJobClient = jenkinsJobClient;
    this.esClients = buildEsClients(properties, searchIndex);
    this.allowedIndices =
        Optional.ofNullable(contentfulConfiguration.getContentTypes())
            .map(
                contentTypes ->
                    contentTypes.stream()
                        .map(ElasticSearchUtils::getEsIdxName)
                        .collect(Collectors.toUnmodifiableSet()))
            .orElse(Set.of());
  }

  /**
   * Builds the ElasticSearch clients used for the synchronization service.
   * The default client if the same ElasticSearch server is configured as a sync index
   */
  private static Map<String, ElasticsearchClient> buildEsClients(
      ContentWsProperties properties, ElasticsearchClient defaultClient) {
    var synchronization = properties.getSynchronization();
    if (synchronization == null || synchronization.getEnvironments() == null) {
      return Collections.emptyMap();
    }
    return synchronization.getEnvironments().entrySet().stream()
        .collect(
            Collectors.toMap(
              Map.Entry::getKey,
                e -> {
                  var index = e.getValue().getIndex();
                  if (index == null || index.equals(properties.getElasticsearch())) {
                    return defaultClient;
                  }
                  return ContentWsConfiguration.searchClient(index);
                }));
  }

  /**
   * Synchronization WebHook.
   * This service listens notification from Contentful WebHooks to syncronize the content of ElasticSearch indices.
   */
  @PostMapping(consumes = CONTENTFUL_CONTENT_TYPE)
  public ResponseEntity<?> sync(HttpServletRequest request) {
    WebHookRequest webHookRequest;
    try {
      webHookRequest = WebHookRequest.fromRequest(request);
    } catch (IllegalArgumentException ex) {
      LOG.warn("Malformed synchronization request: {}", ex.getMessage());
      return ResponseEntity.badRequest().build();
    }
    if (!esClients.containsKey(webHookRequest.getEnv())) {
      LOG.warn("Unknown synchronization environment {}", webHookRequest.getEnv());
      return ResponseEntity.badRequest().build();
    }
    return Optional.ofNullable(webHookRequest.getTopic())
        .map(
            topic -> {
              LOG.info("Action received {}", topic);
              // Only deletions are handled
              if (Topic.EntryUnPublish == topic || Topic.EntryDelete == topic) {
                return deleteDocument(webHookRequest);
              }
              // Rest of recognised topics/commands trigger a full crawl
              return runFullCrawl(webHookRequest.getEnv());
            })
        .orElseGet(
            () -> {
              LOG.warn(
                  "Unsupported operation {}",
                  request.getHeader(WebHookRequest.CONTENTFUL_TOPIC_HEADER));
              return ResponseEntity.badRequest().build();
            });
  }

  /**
   * Deletes a document from ElasticSearch.
   */
  private ResponseEntity<?> deleteDocument(WebHookRequest webHookRequest) {
    String id = webHookRequest.getId();
    String contentTypeId = webHookRequest.getContentTypeId();
    if (id == null || id.isBlank() || contentTypeId == null || contentTypeId.isBlank()) {
      LOG.warn("Deletion request without entry id or content type");
      return ResponseEntity.badRequest().build();
    }
    String index = ElasticSearchUtils.getEsIdxName(contentTypeId);
    if (!allowedIndices.contains(index)) {
      LOG.warn("Deletion request for entry {} in index {}, which is not a content index", id, index);
      return ResponseEntity.badRequest().build();
    }
    try {
      DeleteResponse deleteResponse =
          esClients.get(webHookRequest.getEnv()).delete(d -> d.index(index).id(id));
      LOG.info("Entry {} deleted from {}", id, index);

      if (deleteResponse.result().jsonValue().equalsIgnoreCase("deleted")) {
        return ResponseEntity.ok().build();
      } else {
        return ResponseEntity.notFound().build();
      }
    } catch (IOException | RuntimeException ex) {
      LOG.error("Error deleting entry {} from index {}", id, index, ex);
      return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).build();
    }
  }

  /**
   * Sends a full crawl request to the Jenkins sync job.
   */
  private ResponseEntity<?> runFullCrawl(String environment) {
    return jenkinsJobClient.execute(environment);
  }
}
