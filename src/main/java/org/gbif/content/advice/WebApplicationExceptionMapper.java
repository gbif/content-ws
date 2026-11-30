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
package org.gbif.content.advice;

import org.gbif.content.exception.WebApplicationException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.TypeMismatchException;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;

import io.github.resilience4j.ratelimiter.RequestNotPermitted;

/**
 * Maps exceptions to JSON error responses without exposing exception details to clients.
 */
@ControllerAdvice
public class WebApplicationExceptionMapper {

  private static final Logger LOG = LoggerFactory.getLogger(WebApplicationExceptionMapper.class);

  public WebApplicationExceptionMapper() {}

  @ExceptionHandler({WebApplicationException.class})
  public ResponseEntity<ErrorResponse> handleWebApplicationException(WebApplicationException e) {
    return error(e.getStatus(), e.getMessage());
  }

  @ExceptionHandler({RequestNotPermitted.class})
  public ResponseEntity<ErrorResponse> handleRateLimited(RequestNotPermitted e) {
    return error(HttpStatus.TOO_MANY_REQUESTS.value(), "Too many requests, try again later");
  }

  @ExceptionHandler({TypeMismatchException.class})
  public ResponseEntity<ErrorResponse> handleTypeMismatch(TypeMismatchException e) {
    return error(HttpStatus.BAD_REQUEST.value(), "Invalid parameter " + e.getPropertyName());
  }

  @ExceptionHandler({Exception.class})
  public ResponseEntity<ErrorResponse> handleException(Exception e) {
    // Spring MVC exceptions (404, 405, 415, missing parameters...) carry their own status
    if (e instanceof org.springframework.web.ErrorResponse errorResponse) {
      HttpStatusCode status = errorResponse.getStatusCode();
      HttpStatus resolved = HttpStatus.resolve(status.value());
      return error(status.value(), resolved != null ? resolved.getReasonPhrase() : "Error");
    }
    LOG.error("Unhandled error", e);
    return error(HttpStatus.INTERNAL_SERVER_ERROR.value(), "Internal server error");
  }

  private static ResponseEntity<ErrorResponse> error(int status, String message) {
    return ResponseEntity.status(status)
        .contentType(MediaType.APPLICATION_JSON)
        .body(new ErrorResponse(status, message));
  }
}
