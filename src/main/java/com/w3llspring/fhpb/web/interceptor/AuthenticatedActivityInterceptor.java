package com.w3llspring.fhpb.web.interceptor;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.w3llspring.fhpb.web.model.CustomUserDetails;
import com.w3llspring.fhpb.web.model.User;
import com.w3llspring.fhpb.web.service.user.UserAccountSettingsService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;

/**
 * Records authenticated controller requests and refreshes the user's approximate last-seen time.
 */
@Component
public class AuthenticatedActivityInterceptor implements HandlerInterceptor {

  private static final Logger log = LoggerFactory.getLogger(AuthenticatedActivityInterceptor.class);
  private static final Logger activityLog = LoggerFactory.getLogger("com.w3llspring.fhpb.activity");
  private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
  private static final String REQUEST_ACTIVITY_ATTRIBUTE =
      AuthenticatedActivityInterceptor.class.getName() + ".requestActivity";
  private static final Set<String> PASSIVE_INFRASTRUCTURE_ROUTES =
      Set.of(
          "/apple-touch-icon-precomposed.png",
          "/robots.txt",
          "/site.webmanifest",
          "/sitemap.xml",
          "/sw.js");
  private final UserAccountSettingsService userAccountSettingsService;
  private final boolean activityAuditEnabled;

  public AuthenticatedActivityInterceptor(
      UserAccountSettingsService userAccountSettingsService,
      @Value("${fhpb.activity.audit.enabled:false}") boolean activityAuditEnabled) {
    this.userAccountSettingsService = userAccountSettingsService;
    this.activityAuditEnabled = activityAuditEnabled;
  }

  @Override
  public boolean preHandle(
      HttpServletRequest request, HttpServletResponse response, Object handler) {
    if (!(handler instanceof HandlerMethod)) {
      return true;
    }

    Object patternAttribute = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
    String route = patternAttribute instanceof String pattern ? pattern : "/unresolved-handler";
    if (PASSIVE_INFRASTRUCTURE_ROUTES.contains(route)) {
      return true;
    }

    User user = currentUser();
    if (user == null || user.getId() == null) {
      return true;
    }

    Instant startedAt = Instant.now();
    long startedAtNanos = System.nanoTime();
    refreshLastSeenIfStale(user, startedAt);
    if (!activityAuditEnabled) {
      return true;
    }

    String method = request.getMethod() == null ? "UNKNOWN" : request.getMethod();
    request.setAttribute(
        REQUEST_ACTIVITY_ATTRIBUTE,
        new RequestActivity(user.getId(), startedAt, route, method, startedAtNanos));
    return true;
  }

  @Override
  public void afterCompletion(
      HttpServletRequest request,
      HttpServletResponse response,
      Object handler,
      Exception exception) {
    Object attribute = request.getAttribute(REQUEST_ACTIVITY_ATTRIBUTE);
    if (!(attribute instanceof RequestActivity activity)) {
      return;
    }

    long durationMs = Math.max(0, (System.nanoTime() - activity.startedAtNanos()) / 1_000_000L);
    try {
      activityLog.info(
          OBJECT_MAPPER.writeValueAsString(
              Map.of(
                  "type", "user_activity",
                  "ts", activity.startedAt().toString(),
                  "user_id", activity.userId(),
                  "method", activity.method(),
                  "route", activity.route(),
                  "status", response.getStatus(),
                  "duration_ms", durationMs,
                  "failed", exception != null || response.getStatus() >= 500)));
    } catch (Exception ex) {
      // Activity logging must never interfere with the request being served.
      log.debug("Could not write authenticated activity event: {}", ex.getMessage());
    }
  }

  private void refreshLastSeenIfStale(User user, Instant now) {
    Instant lastSeenAt = user.getLastSeenAt();
    if (lastSeenAt != null
        && !lastSeenAt.isBefore(now.minus(UserAccountSettingsService.LAST_SEEN_WRITE_INTERVAL))) {
      return;
    }

    try {
      userAccountSettingsService.touchLastSeenIfStale(user.getId(), now);
      user.setLastSeenAt(now);
    } catch (RuntimeException ex) {
      log.warn("Could not update last-seen time for user {}: {}", user.getId(), ex.getMessage());
    }
  }

  private User currentUser() {
    Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
    if (authentication == null
        || !authentication.isAuthenticated()
        || authentication instanceof AnonymousAuthenticationToken) {
      return null;
    }

    Object principal = authentication.getPrincipal();
    if (principal instanceof CustomUserDetails details) {
      return details.getUserObject();
    }
    if (principal instanceof User user) {
      return user;
    }
    return null;
  }

  private record RequestActivity(
      Long userId, Instant startedAt, String route, String method, long startedAtNanos) {}
}
