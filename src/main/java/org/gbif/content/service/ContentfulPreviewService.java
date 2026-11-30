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

import org.springframework.stereotype.Service;

import com.contentful.java.cda.CDAClient;
import com.contentful.java.cda.CDAEntry;

import io.github.resilience4j.ratelimiter.annotation.RateLimiter;
import io.github.resilience4j.retry.annotation.Retry;

/**
 * Reads entries from the Contentful Preview API.
 *
 * <p>Kept in its own bean so calls go through the Spring proxy and the rate limiter and retry
 * apply.
 */
@Service
public class ContentfulPreviewService {

  private static final int LEVELS = 2;

  private static final String LOCALE_PARAM = "locale";

  private static final String ALL = "*";

  private final CDAClient cdaPreviewClient;

  public ContentfulPreviewService(CDAClient cdaPreviewClient) {
    this.cdaPreviewClient = cdaPreviewClient;
  }

  @RateLimiter(name = "contentfulApi")
  @Retry(name = "contentfulApiRetry")
  public CDAEntry fetchEntry(String id) {
    return cdaPreviewClient.fetch(CDAEntry.class).include(LEVELS).where(LOCALE_PARAM, ALL).one(id);
  }
}
