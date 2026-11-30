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

import lombok.Data;

/**
 * Content Web Service configuration class.
 */
@Data
public class ContentWsProperties {

  private String esNewsIndex = "news";

  private String esEventsIndex = "event";

  private String esDataUseIndex = "datause";

  private String esProgrammeIndex = "programme";

  private String defaultLocale = "en-GB";

  private String gbifPortalUrl = "http://www.gbif.org/";

  /**
   * Bearer token required to call the Contentful preview endpoint. When it isn't set, the preview
   * endpoint stays public (a warning is logged at startup).
   */
  private String previewToken;

  private SynchronizationProperties synchronization;

  private ElasticsearchProperties elasticsearch;
}
