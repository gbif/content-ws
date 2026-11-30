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

import java.net.URI;
import java.util.function.Function;

import co.elastic.clients.elasticsearch._types.Result;
import co.elastic.clients.elasticsearch.core.DeleteRequest;
import co.elastic.clients.elasticsearch.core.DeleteResponse;
import co.elastic.clients.util.ObjectBuilder;
import org.mockito.ArgumentCaptor;

import co.elastic.clients.elasticsearch.ElasticsearchClient;

import org.gbif.content.ContentWsApplication;
import org.gbif.content.config.ContentWsProperties;
import org.gbif.content.service.JenkinsJobClient;
import org.gbif.content.service.WebHookRequest;
import org.gbif.content.utils.Paths;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.elasticsearch.ElasticsearchRestClientAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.web.servlet.MockMvc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Unit tests for the SyncResource.
 */
@ExtendWith(SpringExtension.class)
@SpringBootTest(
    classes = {ContentWsApplication.class},
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@AutoConfigureMockMvc
@EnableAutoConfiguration(exclude = {
    ElasticsearchRestClientAutoConfiguration.class
})
public class SyncResourceTest {

  @Autowired
  private MockMvc mockMvc;

  @MockBean
  @Qualifier("searchClient")
  private ElasticsearchClient searchIndex;

  @Autowired private ContentWsProperties properties;

  @MockBean
  private JenkinsJobClient jenkinsJobClient;

  @BeforeEach
  public void setup() {
    when(jenkinsJobClient.execute("dev")).thenReturn(ResponseEntity.accepted().build());
  }

  private static final String ENTRY_BODY =
      "{\"sys\": {\"type\": \"Entry\", \"id\": \"82531\","
          + " \"contentType\": {\"sys\": {\"type\": \"Link\", \"linkType\": \"ContentType\","
          + " \"id\": \"%s\"}}}}";

  /**
   * Builds the test credentials.
   */
  private String getAuthCredentials() {
    return "Bearer " + properties.getSynchronization().getWebhookToken();
  }

  private static MockHttpServletRequestBuilder syncRequest(
      URI uri, String contentTypeId, WebHookRequest.Topic topic) {
    return post(uri)
        .param("env", "dev")
        .content(String.format(ENTRY_BODY, contentTypeId))
        .contentType(SyncResource.CONTENTFUL_CONTENT_TYPE)
        .header(WebHookRequest.CONTENTFUL_TOPIC_HEADER, topic.getValue());
  }

  private static MockHttpServletRequestBuilder publishRequest(URI uri) {
    return syncRequest(uri, "DataUse", WebHookRequest.Topic.EntryPublish);
  }

  /**
   * Test a synchronization call.
   */
  @Test
  public void testSync() throws Exception {
    mockMvc
        .perform(
            publishRequest(URI.create(Paths.SYNC_RESOURCE_PATH))
                .header(HttpHeaders.AUTHORIZATION, getAuthCredentials()))
        .andExpect(status().isAccepted());
  }

  @Test
  public void testSyncWithoutTokenIsUnauthorized() throws Exception {
    mockMvc
        .perform(publishRequest(URI.create(Paths.SYNC_RESOURCE_PATH)))
        .andExpect(status().isUnauthorized());
    verifyNoInteractions(jenkinsJobClient);
  }

  @Test
  public void testSyncWithWrongTokenIsUnauthorized() throws Exception {
    mockMvc
        .perform(
            publishRequest(URI.create(Paths.SYNC_RESOURCE_PATH))
                .header(HttpHeaders.AUTHORIZATION, "Bearer not-the-webhook-token"))
        .andExpect(status().isUnauthorized());
    // The Jenkins token must not be accepted by the webhook
    mockMvc
        .perform(
            publishRequest(URI.create(Paths.SYNC_RESOURCE_PATH))
                .header(
                    HttpHeaders.AUTHORIZATION,
                    "Bearer " + properties.getSynchronization().getToken()))
        .andExpect(status().isUnauthorized());
    verifyNoInteractions(jenkinsJobClient);
  }

  /**
   * Percent-encoded paths are routed to the sync resource, so they must be protected too.
   */
  @Test
  public void testEncodedSyncPathWithoutTokenIsUnauthorized() throws Exception {
    for (String path : new String[] {"/content/%73ync", "/content/syn%63", "/content/%73%79%6e%63"}) {
      mockMvc.perform(publishRequest(URI.create(path))).andExpect(status().isUnauthorized());
    }
    verifyNoInteractions(jenkinsJobClient);
  }

  @Test
  public void testUnknownEnvironmentIsBadRequest() throws Exception {
    mockMvc
        .perform(
            post(Paths.SYNC_RESOURCE_PATH)
                .param("env", "nope")
                .content(String.format(ENTRY_BODY, "DataUse"))
                .contentType(SyncResource.CONTENTFUL_CONTENT_TYPE)
                .header(
                    WebHookRequest.CONTENTFUL_TOPIC_HEADER,
                    WebHookRequest.Topic.EntryPublish.getValue())
                .header(HttpHeaders.AUTHORIZATION, getAuthCredentials()))
        .andExpect(status().isBadRequest());
    verifyNoInteractions(jenkinsJobClient);
  }

  @Test
  public void testDeleteFromNonContentIndexIsBadRequest() throws Exception {
    mockMvc
        .perform(
            syncRequest(
                    URI.create(Paths.SYNC_RESOURCE_PATH),
                    "some-other-index",
                    WebHookRequest.Topic.EntryDelete)
                .header(HttpHeaders.AUTHORIZATION, getAuthCredentials()))
        .andExpect(status().isBadRequest());
    verifyNoInteractions(searchIndex);
  }

  @Test
  public void testMalformedBodyIsBadRequest() throws Exception {
    for (String body : new String[] {"{not json", "", "[]", "\"text\""}) {
      mockMvc
          .perform(
              post(Paths.SYNC_RESOURCE_PATH)
                  .param("env", "dev")
                  .content(body)
                  .contentType(SyncResource.CONTENTFUL_CONTENT_TYPE)
                  .header(
                      WebHookRequest.CONTENTFUL_TOPIC_HEADER,
                      WebHookRequest.Topic.EntryPublish.getValue())
                  .header(HttpHeaders.AUTHORIZATION, getAuthCredentials()))
          .andExpect(status().isBadRequest());
    }
    verifyNoInteractions(jenkinsJobClient);
  }

  @Test
  @SuppressWarnings("unchecked")
  public void testDeleteFromContentIndex() throws Exception {
    when(searchIndex.delete(any(Function.class)))
        .thenReturn(
            DeleteResponse.of(
                d ->
                    d.index("datause")
                        .id("82531")
                        .result(Result.Deleted)
                        .version(1L)
                        .seqNo(1L)
                        .primaryTerm(1L)
                        .shards(sh -> sh.total(1).successful(1).failed(0))));

    mockMvc
        .perform(
            syncRequest(
                    URI.create(Paths.SYNC_RESOURCE_PATH), "DataUse", WebHookRequest.Topic.EntryDelete)
                .header(HttpHeaders.AUTHORIZATION, getAuthCredentials()))
        .andExpect(status().isOk());

    ArgumentCaptor<Function<DeleteRequest.Builder, ObjectBuilder<DeleteRequest>>> captor =
        ArgumentCaptor.forClass(Function.class);
    verify(searchIndex).delete(captor.capture());
    DeleteRequest request = captor.getValue().apply(new DeleteRequest.Builder()).build();
    assertEquals("datause", request.index());
    assertEquals("82531", request.id());
    verifyNoInteractions(jenkinsJobClient);
  }
}
