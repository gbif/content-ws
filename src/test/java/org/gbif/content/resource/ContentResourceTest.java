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

import org.gbif.content.ContentWsApplication;
import org.gbif.content.config.ContentWsProperties;
import org.gbif.content.service.ContentfulPreviewService;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.elasticsearch.ElasticsearchRestClientAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import com.contentful.java.cda.CDAEntry;
import com.contentful.java.cda.CDAResourceNotFoundException;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import io.github.resilience4j.ratelimiter.RateLimiter;
import io.github.resilience4j.ratelimiter.RequestNotPermitted;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Authorization and validation of the content endpoints.
 */
@SpringBootTest(classes = {ContentWsApplication.class})
@ActiveProfiles("test")
@AutoConfigureMockMvc
@EnableAutoConfiguration(exclude = {ElasticsearchRestClientAutoConfiguration.class})
public class ContentResourceTest {

  @Autowired private MockMvc mockMvc;

  @Autowired private ContentWsProperties properties;

  @MockBean
  @Qualifier("searchClient")
  private ElasticsearchClient searchIndex;

  @MockBean private ContentfulPreviewService previewService;

  private String previewAuth() {
    return "Bearer " + properties.getPreviewToken();
  }

  @Test
  public void testPreviewWithoutTokenIsUnauthorized() throws Exception {
    mockMvc.perform(get("/content/abc/preview")).andExpect(status().isUnauthorized());
    mockMvc
        .perform(get(java.net.URI.create("/content/%61bc/preview")))
        .andExpect(status().isUnauthorized());
    verifyNoInteractions(previewService);
  }

  @Test
  public void testPreviewWithWebhookTokenIsForbidden() throws Exception {
    mockMvc
        .perform(
            get("/content/abc/preview")
                .header(
                    HttpHeaders.AUTHORIZATION,
                    "Bearer " + properties.getSynchronization().getWebhookToken()))
        .andExpect(status().isForbidden());
    verifyNoInteractions(previewService);
  }

  @Test
  public void testPreviewWithPreviewToken() throws Exception {
    when(previewService.fetchEntry("abc"))
        .thenThrow(new CDAResourceNotFoundException(CDAEntry.class, "abc"));
    mockMvc
        .perform(get("/content/abc/preview").header(HttpHeaders.AUTHORIZATION, previewAuth()))
        .andExpect(status().isNotFound());
  }

  /**
   * An entry whose id is "sync" is previewed with the preview token, not the webhook token.
   */
  @Test
  public void testPreviewOfEntryNamedSyncUsesPreviewToken() throws Exception {
    when(previewService.fetchEntry("sync"))
        .thenThrow(new CDAResourceNotFoundException(CDAEntry.class, "sync"));
    mockMvc
        .perform(get("/content/sync/preview").header(HttpHeaders.AUTHORIZATION, previewAuth()))
        .andExpect(status().isNotFound());
  }

  @Test
  public void testRateLimitedPreviewIsTooManyRequests() throws Exception {
    when(previewService.fetchEntry(anyString()))
        .thenThrow(RequestNotPermitted.createRequestNotPermitted(RateLimiter.ofDefaults("test")));
    mockMvc
        .perform(get("/content/abc/preview").header(HttpHeaders.AUTHORIZATION, previewAuth()))
        .andExpect(status().isTooManyRequests())
        .andExpect(jsonPath("$.code").value(429));
  }

  @Test
  public void testInvalidIdIsBadRequest() throws Exception {
    mockMvc
        .perform(get(java.net.URI.create("/content/a%20b")))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("Invalid id"));
    mockMvc
        .perform(
            get(java.net.URI.create("/content/a%20b/preview"))
                .header(HttpHeaders.AUTHORIZATION, previewAuth()))
        .andExpect(status().isBadRequest());
    verifyNoInteractions(searchIndex, previewService);
  }
}
