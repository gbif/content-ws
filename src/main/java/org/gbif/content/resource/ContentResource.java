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

import org.gbif.content.crawl.conf.ContentCrawlConfiguration;
import org.gbif.content.crawl.contentful.crawl.EsDocBuilder;
import org.gbif.content.crawl.contentful.crawl.VocabularyTerms;
import org.gbif.content.crawl.es.ElasticSearchUtils;
import org.gbif.content.exception.WebApplicationException;
import org.gbif.content.service.ContentfulPreviewService;

import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch.core.SearchResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.contentful.java.cda.CDAEntry;
import com.contentful.java.cda.CDAResourceNotFoundException;
import com.contentful.java.cma.CMAClient;
import com.contentful.java.cma.model.CMAContentType;

import lombok.SneakyThrows;

@RequestMapping(value = "content", produces = MediaType.APPLICATION_JSON_VALUE)
@RestController
public class ContentResource {

  private static final String CONTENT_ALIAS = "content";

  /** Contentful entry ids: letters, digits, '.', '_' and '-', at most 64 characters. */
  private static final Pattern ENTRY_ID = Pattern.compile("^[a-zA-Z0-9._-]{1,64}$");

  private final ElasticsearchClient esClient;

  private final ContentfulPreviewService previewService;

  private final CMAClient cmaClient;

  private final VocabularyTerms vocabularyTerms;

  private final ContentCrawlConfiguration.Contentful configuration;

  private String projectContentId;

  private final Set<String> tagFields;

  @Autowired
  public ContentResource(
      ElasticsearchClient esClient,
      ContentfulPreviewService previewService,
      VocabularyTerms vocabularyTerms,
      ContentCrawlConfiguration.Contentful configuration,
      CMAClient cmaClient) {
    this.esClient = esClient;
    this.previewService = previewService;
    this.vocabularyTerms = vocabularyTerms;
    this.configuration = configuration;
    this.cmaClient = cmaClient;
    this.tagFields =
        configuration.getContentTypes().stream()
            .map(contentType -> ElasticSearchUtils.toFieldNameFormat(contentType) + "Tag")
            .collect(Collectors.toSet());
  }

  private String getProjectContentId() {
    if (projectContentId == null) {
      this.projectContentId = lookUpProjectContentId();
    }
    return projectContentId;
  }

  private String lookUpProjectContentId() {
    return cmaClient.contentTypes().fetchAll().getItems().stream()
        .filter(
            cmaContentType ->
                cmaContentType.getName().equalsIgnoreCase(configuration.getProjectContentType()))
        .findFirst()
        .map(CMAContentType::getId)
        .orElseThrow(() -> new RuntimeException("Project Content Type not Found"));
  }

  /**
   * Gets the content element from Elasticsearch.
   */
  @GetMapping("{id}")
  public ResponseEntity<Map<String, Object>> getContent(@PathVariable("id") String id) {
    validateId(id);
    return ResponseEntity.of(getEsDoc(id));
  }

  @SneakyThrows
  private Optional<Map<String, Object>> getEsDoc(String id) {
    SearchResponse<Map> searchResponse =
        esClient.search(
            s -> s
                .index(CONTENT_ALIAS)
                .query(q -> q.term(t -> t.field("id").value(v -> v.stringValue(id))))
                .size(1),
            Map.class);

    return !searchResponse.hits().hits().isEmpty()
        ? Optional.ofNullable(searchResponse.hits().hits().get(0).source())
        : Optional.empty();
  }

  /**
   * Get the tags fields of an es document.
   */
  private Map<String, Object> getTagFields(Map<String, Object> sourceMap) {
    return sourceMap.entrySet().stream()
        .filter(entry -> tagFields.contains(entry.getKey()))
        .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
  }

  /**
   * Builds a content response using the Contentful preview API.
   */
  @GetMapping("{id}/preview")
  public ResponseEntity<Map<String, Object>> getContentPreview(@PathVariable("id") String id) {
    validateId(id);
    try {
      CDAEntry cdaEntry = previewService.fetchEntry(id);
      Map<String, Object> esDoc =
          new EsDocBuilder(cdaEntry, vocabularyTerms, getProjectContentId(), o -> {}).toEsDoc();
      getEsDoc(id).map(this::getTagFields).ifPresent(esDoc::putAll);
      return ResponseEntity.ok(esDoc);
    } catch (CDAResourceNotFoundException ex) {
      return ResponseEntity.of(Optional.empty());
    }
  }

  private static void validateId(String id) {
    if (!ENTRY_ID.matcher(id).matches()) {
      throw new WebApplicationException("Invalid id", HttpStatus.BAD_REQUEST);
    }
  }
}
