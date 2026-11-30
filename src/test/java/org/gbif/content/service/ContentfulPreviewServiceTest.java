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

import org.gbif.content.ContentWsApplication;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.elasticsearch.ElasticsearchRestClientAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.context.ActiveProfiles;

import com.contentful.java.cda.CDAClient;
import com.contentful.java.cda.CDAEntry;
import com.contentful.java.cda.FetchQuery;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import io.github.resilience4j.ratelimiter.RequestNotPermitted;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Checks that calls to the Contentful Preview API go through the rate limiter.
 */
@SpringBootTest(
    classes = {ContentWsApplication.class},
    properties = {
      "resilience4j.ratelimiter.instances.contentfulApi.limitForPeriod=2",
      "resilience4j.ratelimiter.instances.contentfulApi.limitRefreshPeriod=60s",
      "resilience4j.ratelimiter.instances.contentfulApi.timeoutDuration=100ms"
    })
@ActiveProfiles("test")
@EnableAutoConfiguration(exclude = {ElasticsearchRestClientAutoConfiguration.class})
public class ContentfulPreviewServiceTest {

  @MockBean
  @Qualifier("searchClient")
  private ElasticsearchClient searchIndex;

  @MockBean private CDAClient cdaPreviewClient;

  @Autowired private ContentfulPreviewService previewService;

  @Test
  @SuppressWarnings("unchecked")
  public void testPreviewCallsAreRateLimited() {
    FetchQuery<CDAEntry> query = mock(FetchQuery.class);
    when(cdaPreviewClient.fetch(CDAEntry.class)).thenReturn(query);
    when(query.include(anyInt())).thenReturn(query);
    when(query.where(anyString(), anyString())).thenReturn(query);
    when(query.one(anyString())).thenReturn(mock(CDAEntry.class));

    previewService.fetchEntry("a");
    previewService.fetchEntry("b");
    assertThrows(RequestNotPermitted.class, () -> previewService.fetchEntry("c"));
  }
}
