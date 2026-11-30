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

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.elasticsearch.ElasticsearchRestClientAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import co.elastic.clients.elasticsearch.ElasticsearchClient;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Validation of the feed parameters: invalid values are rejected before querying Elasticsearch.
 */
@SpringBootTest(classes = {ContentWsApplication.class})
@ActiveProfiles("test")
@AutoConfigureMockMvc
@EnableAutoConfiguration(exclude = {ElasticsearchRestClientAutoConfiguration.class})
public class EventsResourceTest {

  @Autowired private MockMvc mockMvc;

  @MockBean
  @Qualifier("searchClient")
  private ElasticsearchClient searchIndex;

  @Test
  public void testLimitOutOfRangeIsBadRequest() throws Exception {
    for (String path :
        new String[] {
          "/newsroom/news/rss",
          "/newsroom/uses/rss",
          "/newsroom/events/upcoming.xml",
          "/newsroom/events/calendar/upcoming.ics"
        }) {
      for (String limit : new String[] {"0", "-1", String.valueOf(EventsResource.MAX_LIMIT + 1)}) {
        mockMvc
            .perform(get(path).param("limit", limit))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value(400));
      }
    }
    verifyNoInteractions(searchIndex);
  }

  @Test
  public void testNonNumericLimitIsBadRequest() throws Exception {
    mockMvc
        .perform(get("/newsroom/news/rss").param("limit", "abc"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("Invalid parameter limit"));
    verifyNoInteractions(searchIndex);
  }

  @Test
  public void testInvalidLanguageIsBadRequest() throws Exception {
    for (String path :
        new String[] {"/newsroom/news/json/BID/x", "/newsroom/news/rss/BID/en-GB-toolong-tags-x"}) {
      mockMvc.perform(get(path)).andExpect(status().isBadRequest());
    }
    mockMvc
        .perform(get(java.net.URI.create("/newsroom/news/json/BID/%3Cscript%3E")))
        .andExpect(status().isBadRequest());
    verifyNoInteractions(searchIndex);
  }
}
