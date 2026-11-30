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

import co.elastic.clients.elasticsearch.core.search.Hit;

import org.gbif.content.config.ContentWsProperties;
import org.gbif.content.exception.WebApplicationException;
import org.gbif.content.utils.ConversionUtil;

import java.io.IOException;
import java.io.StringWriter;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.Map;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch.core.GetRequest;
import co.elastic.clients.elasticsearch.core.GetResponse;
import co.elastic.clients.elasticsearch.core.SearchRequest;
import co.elastic.clients.elasticsearch.core.SearchResponse;
import co.elastic.clients.elasticsearch._types.query_dsl.DateRangeQuery;
import co.elastic.clients.elasticsearch._types.query_dsl.BoolQuery;
import co.elastic.clients.elasticsearch._types.query_dsl.Query;
import co.elastic.clients.elasticsearch._types.SortOrder;
import co.elastic.clients.elasticsearch._types.query_dsl.MatchAllQuery;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.rometools.rome.feed.synd.SyndEntry;
import com.rometools.rome.feed.synd.SyndFeed;
import com.rometools.rome.feed.synd.SyndFeedImpl;
import com.rometools.rome.io.FeedException;
import com.rometools.rome.io.SyndFeedOutput;

import biweekly.Biweekly;
import biweekly.ICalendar;

/**
 * Resource class that provides RSS and iCal feeds for events and news.
 */
@RequestMapping(value = "newsroom", produces = MediaType.APPLICATION_JSON_VALUE)
@RestController
public class EventsResource {

  private static final Logger LOG = LoggerFactory.getLogger(EventsResource.class);

  private static final String START_FIELD = "start";

  private static final String CREATED_AT_FIELD = "createdAt";

  private static final String GBIF_REGION_FIELD = "gbifRegion";

  /** BCP 47-like language tag, e.g. en, en-GB, zh-Hant-TW. */
  private static final Pattern LANGUAGE_TAG =
      Pattern.compile("^[a-zA-Z]{2,3}([-_][a-zA-Z0-9]{2,8}){0,3}$");

  /**
   * Maximum number of results a feed request may ask for.
   */
  static final int MAX_LIMIT = 100;

  /**
   * Default page size for ElasticSearch
   */
  private static final int DEFAULT_SIZE = 10;

  /**
   * Default page size for iCal feeds
   */
  private static final int CALENDAR_DEFAULT_SIZE = 30;

  private static final Query UPCOMING_EVENTS =
    Query.of(q -> q.range(r -> r.date(DateRangeQuery.of(d -> d.field(START_FIELD).gte("now/d")))));

  private static final Query SEARCHABLE =
      Query.of(q -> q.term(t -> t.field("searchable").value(true)));

  /** RFC 5545 registered media type */
  private static final String MEDIA_TYPE_CAL = "text/calendar";

  private final ElasticsearchClient esClient;

  private final ContentWsProperties configuration;

  /**
   * Creates a new Rss Feed using the common GBIF content.
   */
  private static SyndFeed newEventsFeed() {
    SyndFeed feed = new SyndFeedImpl();
    feed.setFeedType("rss_2.0");
    feed.setTitle("Upcoming events");
    feed.setDescription("GBIF Upcoming News");
    feed.setLanguage("en");
    feed.setLink("http://www.gbif.org/newsroom/events/upcoming.xml");
    return feed;
  }

  /**
   * Creates a new Rss Feed using the common GBIF content.
   */
  private static SyndFeed newNewsFeed() {
    SyndFeed feed = new SyndFeedImpl();
    feed.setFeedType("rss_2.0");
    feed.setTitle("GBIF news feed");
    feed.setDescription("GBIF News");
    feed.setLanguage("en");
    feed.setLink("http://www.gbif.org/newsroom/news/rss");
    return feed;
  }

  /**
   * Full constructor.
   *
   * @param esClient      ElasticSearch client
   * @param configuration configuration settings
   */
  public EventsResource(ElasticsearchClient esClient, ContentWsProperties configuration) {
    this.esClient = esClient;
    this.configuration = configuration;
  }

  /**
   * Upcoming events in iCal format.
   */
  @GetMapping(path = "events/calendar/upcoming.ics", produces = MEDIA_TYPE_CAL)
  public String getUpcomingEventsICal(
      @RequestParam(value = "limit", required = false) Integer limit) {
    ICalendar iCal = new ICalendar();
    executeQuery(
            UPCOMING_EVENTS,
            START_FIELD,
            configuration.getEsEventsIndex(),
            limit,
            CALENDAR_DEFAULT_SIZE,
            SortOrder.Asc)
        .hits()
        .hits()
        .forEach(
            searchHit -> {
              try {
                iCal.addEvent(
                    ConversionUtil.toVEvent(
                        searchHit,
                        configuration.getDefaultLocale(),
                        configuration.getGbifPortalUrl() + configuration.getEsEventsIndex()));
              } catch (DateTimeParseException ex) {
                LOG.warn(
                    "Skipping event {} in calendar feed due to unparsable date: {}",
                    searchHit.id(),
                    ex.getMessage());
              }
            });
    return Biweekly.write(iCal).go();
  }

  /**
   * Upcoming events RSS feed.
   */
  @GetMapping(path = "events/upcoming.xml", produces = MediaType.APPLICATION_ATOM_XML_VALUE)
  public String getUpComingEvents(@RequestParam(value = "limit", required = false) Integer limit) {
    return toXmlAtomFeed(
        newEventsFeed(),
        UPCOMING_EVENTS,
        START_FIELD,
        configuration.getEsEventsIndex(),
        limit,
        SortOrder.Asc);
  }

  /**
   * Single event RSS feed in Atom format.
   */
  @GetMapping(
      path = {"events/{eventId}", "events/{eventId}.ics"},
      produces = MEDIA_TYPE_CAL)
  public ResponseEntity<String> getEvent(@PathVariable("eventId") String eventId) {
    try {
      GetResponse<Map> response = esClient.get(
          GetRequest.of(g -> g.index(configuration.getEsEventsIndex()).id(eventId)),
          Map.class);

      return Optional.ofNullable(
              ConversionUtil.toVEvent(
                  response,
                  configuration.getDefaultLocale(),
                  configuration.getGbifPortalUrl() + configuration.getEsEventsIndex()))
          .map(
              event -> {
                ICalendar iCal = new ICalendar();
                iCal.addEvent(event);
                return ResponseEntity.ok(Biweekly.write(iCal).go());
              })
          .orElse(new ResponseEntity<>(HttpStatus.NOT_FOUND));
    } catch (IOException ex) {
      LOG.error("Error getting event {}", eventId, ex);
      throw new WebApplicationException(
          "Error querying content", HttpStatus.INTERNAL_SERVER_ERROR);
    }
  }

  /**
   * News RSS feeds.
   */
  @GetMapping(path = "news/rss", produces = MediaType.APPLICATION_ATOM_XML_VALUE)
  public String getNews(@RequestParam(value = "limit", required = false) Integer limit) {
    return toXmlAtomFeed(
        newNewsFeed(), null, CREATED_AT_FIELD, configuration.getEsNewsIndex(), limit);
  }

  /**
   * New RSS feed for GBIF region.
   */
  @GetMapping(path = "news/rss/{gbifRegion}", produces = MediaType.APPLICATION_ATOM_XML_VALUE)
  public String getNewsByRegion(
      @PathVariable("gbifRegion") String region,
      @RequestParam(value = "limit", required = false) Integer limit) {
    return toXmlAtomFeed(
        newNewsFeed(),
        Query.of(q -> q.term(t -> t.field(GBIF_REGION_FIELD).value(region))),
        CREATED_AT_FIELD,
        configuration.getEsNewsIndex(),
        limit);
  }

  /**
   * News RSS feed for a program and language.
   */
  @GetMapping(
      path = "news/rss/{acronym}/{language}",
      produces = MediaType.APPLICATION_ATOM_XML_VALUE)
  public String getProgramNews(
      @PathVariable("acronym") String acronym,
      @PathVariable("language") String language,
      @RequestParam(value = "limit", required = false) Integer limit) {
    String locale = getLocale(language);
    return toXmlAtomFeed(
        newNewsFeed(),
        Query.of(q -> q.term(t -> t.field("programmeTag").value(findProgrammeId(acronym)))),
        CREATED_AT_FIELD,
        configuration.getEsNewsIndex(),
        locale,
        limit);
  }

  /**
   * JSON News for a program and language.
   */
  @GetMapping(path = "news/json/{acronym}/{language}", produces = MediaType.APPLICATION_JSON_VALUE)
  public List<SyndEntry> getProgrammeNewsJson(
      @PathVariable("acronym") String acronym,
      @PathVariable("language") String language,
      @RequestParam(value = "limit", required = false) Integer limit) {
    String locale = getLocale(language);
    return executeQuery(
            Query.of(q -> q.term(t -> t.field("programmeTag").value(findProgrammeId(acronym)))),
            CREATED_AT_FIELD,
            configuration.getEsNewsIndex(),
            limit)
        .hits()
        .hits()
        .stream()
        .map(
            searchHit ->
                ConversionUtil.toFeedEntry(
                    searchHit,
                    locale,
                    configuration.getGbifPortalUrl() + configuration.getEsNewsIndex()))
        .toList();
  }

  /**
   * Data uses RSS feed.
   */
  @GetMapping(path = "uses/rss", produces = MediaType.APPLICATION_ATOM_XML_VALUE)
  public String getDataUses(@RequestParam(value = "limit", required = false) Integer limit) {
    return toXmlAtomFeed(
        newNewsFeed(), null, CREATED_AT_FIELD, configuration.getEsDataUseIndex(), limit);
  }

  /**
   * Parse language into a Locale.
   */
  private String getLocale(String language) {
    if (language == null) {
      return configuration.getDefaultLocale();
    }
    if (!LANGUAGE_TAG.matcher(language).matches()) {
      throw new WebApplicationException("Language is not supported", HttpStatus.BAD_REQUEST);
    }
    return language;
  }

  /**
   * Validates the requested number of results.
   */
  private static int getSize(Integer limit, int defaultSize) {
    if (limit == null) {
      return defaultSize;
    }
    if (limit < 1 || limit > MAX_LIMIT) {
      throw new WebApplicationException(
          String.format("limit must be between 1 and %d", MAX_LIMIT), HttpStatus.BAD_REQUEST);
    }
    return limit;
  }

  /**
   * Builds a programme:id query builder.
   */
  private Query programmeQuery(String acronym) {
    return Query.of(q -> q.term(t -> t
      .field("programmeTag")
      .value(findProgrammeId(acronym))
    ));
  }

  /**
   * Finds the programme id by its acronym.
   */
  private String findProgrammeId(String acronym) {
    SearchResponse<Map> response =
        executeQuery(
            Query.of(q -> q.term(t -> t.field("acronym").value(acronym))),
            CREATED_AT_FIELD,
            configuration.getEsProgrammeIndex(),
            1);
    return response.hits().hits().stream()
        .map(Hit::id)
        .findFirst()
        .orElseThrow(
            () ->
                new WebApplicationException(
                    String.format("Project acronym %s not found", acronym),
                    HttpStatus.BAD_REQUEST));
  }

  /**
   * Executes a query and translates the results into XML Atom Feeds.
   */
  private String toXmlAtomFeed(
      SyndFeed feed, Query filter, String dateSortField, String idxName, Integer limit) {
    return toXmlAtomFeed(
        feed, filter, dateSortField, idxName, configuration.getDefaultLocale(), limit, SortOrder.Desc);
  }

  private String toXmlAtomFeed(
      SyndFeed feed,
      Query filter,
      String dateSortField,
      String idxName,
      Integer limit,
      SortOrder sortOrder) {
    return toXmlAtomFeed(
        feed, filter, dateSortField, idxName, configuration.getDefaultLocale(), limit, sortOrder);
  }

  /**
   * Executes a query and translates the results into XML Atom Feeds.
   */
  private String toXmlAtomFeed(
      SyndFeed feed,
      Query filter,
      String dateSortField,
      String idxName,
      String locale,
      Integer limit) {
    return toXmlAtomFeed(feed, filter, dateSortField, idxName, locale, limit, SortOrder.Desc);
  }

  private String toXmlAtomFeed(
      SyndFeed feed,
      Query filter,
      String dateSortField,
      String idxName,
      String locale,
      Integer limit,
      SortOrder sortOrder) {
    try {
      feed.setEntries(
          executeQuery(filter, dateSortField, idxName, limit, sortOrder).hits().hits().stream()
              .map(
                  searchHit ->
                      ConversionUtil.toFeedEntry(
                          searchHit, locale, configuration.getGbifPortalUrl() + idxName))
              .toList());
      StringWriter writer = new StringWriter();
      new SyndFeedOutput().output(feed, writer);
      return writer.toString();
    } catch (IOException | FeedException ex) {
      LOG.error("Error generating events RSS feed", ex);

      throw new WebApplicationException(
          "Error generating events RSS feed", HttpStatus.INTERNAL_SERVER_ERROR);
    }
  }

  private SearchResponse<Map> executeQuery(
      Query filter, String dateSortField, String idxName, Integer limit) {
    return executeQuery(filter, dateSortField, idxName, limit, DEFAULT_SIZE, SortOrder.Desc);
  }

  private SearchResponse<Map> executeQuery(
      Query filter,
      String dateSortField,
      String idxName,
      Integer limit,
      SortOrder sortOrder) {
    return executeQuery(filter, dateSortField, idxName, limit, DEFAULT_SIZE, sortOrder);
  }

  private SearchResponse<Map> executeQuery(
      Query filter,
      String dateSortField,
      String idxName,
      Integer limit,
      int defaultSize,
      SortOrder sortOrder) {
    return executeQuery(null, filter, dateSortField, idxName, limit, defaultSize, sortOrder);
  }

  private SearchResponse<Map> executeQuery(
      String query,
      Query filter,
      String dateSortField,
      String idxName,
      Integer limit,
      int defaultSize,
      SortOrder sortOrder) {
    try {
      BoolQuery.Builder boolQueryBuilder = new BoolQuery.Builder()
          .filter(SEARCHABLE);

      if (query == null) {
        boolQueryBuilder.must(MatchAllQuery.of(m -> m));
      } else {
        boolQueryBuilder.must(Query.of(q -> q.wrapper(w -> w.query(query))));
      }
      Optional.ofNullable(filter).ifPresent(boolQueryBuilder::filter);

      return esClient.search(
          SearchRequest.of(s -> s
              .index(idxName)
              .query(boolQueryBuilder.build())
              .sort(sort -> sort.field(f -> f.field(dateSortField).order(sortOrder)))
              .size(getSize(limit, defaultSize))),
          Map.class);
    } catch (IOException ex) {
      LOG.error("Error querying index {}", idxName, ex);
      throw new WebApplicationException(
          "Error querying content", HttpStatus.INTERNAL_SERVER_ERROR);
    }
  }
}
