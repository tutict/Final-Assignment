package com.tutict.finalassignmentcloud.traffic.controller;

import com.tutict.finalassignmentcloud.exception.DependencyUnavailableException;
import com.tutict.finalassignmentcloud.dto.response.UserProfileResponse;
import com.tutict.finalassignmentcloud.entity.AppealRecord;
import com.tutict.finalassignmentcloud.entity.AppealReview;
import com.tutict.finalassignmentcloud.traffic.service.AppealRecordService;
import com.tutict.finalassignmentcloud.traffic.service.AppealReviewService;
import com.tutict.finalassignmentcloud.traffic.service.BusinessRecordViewService;
import com.tutict.finalassignmentcloud.traffic.service.DriverAccessService;
import com.tutict.finalassignmentcloud.traffic.service.TrafficUserProfileService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.security.RolesAllowed;
import com.tutict.finalassignmentcloud.reliability.IdempotencyReplayException;
import com.tutict.finalassignmentcloud.reliability.IdempotencyConflictException;
import com.tutict.finalassignmentcloud.reliability.IdempotencyInProgressException;
import com.tutict.finalassignmentcloud.reliability.IdempotencyOutcome;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

@RestController
@RequestMapping("/api/appeals")
@Tag(name = "Appeal Management", description = "违法申诉记录及复核管理接口")
@SecurityRequirement(name = "bearerAuth")
@RolesAllowed({"SUPER_ADMIN", "ADMIN", "APPEAL_REVIEWER"})
public class AppealManagementController {

    private static final Logger LOG = Logger.getLogger(AppealManagementController.class.getName());
    private static final Set<String> ELEVATED_ROLES = Set.of("SUPER_ADMIN", "ADMIN", "APPEAL_REVIEWER");

    private final AppealRecordService appealRecordService;
    private final AppealReviewService appealReviewService;
    private final DriverAccessService driverAccessService;
    private final TrafficUserProfileService userProfileService;
    private final BusinessRecordViewService businessRecordViewService;

    public AppealManagementController(AppealRecordService appealRecordService,
                                      AppealReviewService appealReviewService,
                                      DriverAccessService driverAccessService,
                                      TrafficUserProfileService userProfileService,
                                      BusinessRecordViewService businessRecordViewService) {
        this.appealRecordService = appealRecordService;
        this.appealReviewService = appealReviewService;
        this.driverAccessService = driverAccessService;
        this.userProfileService = userProfileService;
        this.businessRecordViewService = businessRecordViewService;
    }

    @PostMapping
    @RolesAllowed({"USER", "ADMIN", "APPEAL_REVIEWER", "SUPER_ADMIN"})
    @Operation(summary = "创建申诉记录")
    public ResponseEntity<AppealRecord> createAppeal(@RequestBody AppealRecord request,
                                                     @RequestHeader(value = "Idempotency-Key", required = false)
                                                     String idempotencyKey,
                                                     Authentication authentication) {
        boolean useIdempotency = hasKey(idempotencyKey);
        try {
            if (authentication != null && authentication.isAuthenticated()) {
                request.setCreatedBy(authentication.getName());
            }
            if (driverAccessService.isRegularUser(authentication, ELEVATED_ROLES)) {
                UserProfileResponse profile = userProfileService.getCurrentUserProfile(authentication);
                if (profile.getDriverId() == null) {
                    return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
                }
                request.setDriverId(profile.getDriverId());
            }
            AppealRecord saved = appealRecordService.createAppeal(request, idempotencyKey);
            return ResponseEntity.status(HttpStatus.CREATED).body(enrich(saved));
        } catch (com.tutict.finalassignmentcloud.reliability.IdempotencyReplayException ex) {
            return ResponseEntity.status(HttpStatus.ALREADY_REPORTED).build();
        } catch (com.tutict.finalassignmentcloud.reliability.IdempotencyConflictException ex) {
            return ResponseEntity.status(HttpStatus.CONFLICT).build();
        } catch (com.tutict.finalassignmentcloud.reliability.IdempotencyInProgressException ex) {
            return ResponseEntity.status(HttpStatus.CONFLICT).build();
        } catch (Exception ex) {
            if (useIdempotency && !IdempotencyOutcome.isControl(ex)) {
                appealRecordService.markHistoryFailure(idempotencyKey, ex.getMessage());
            }
            LOG.log(IdempotencyOutcome.isControl(ex) ? Level.INFO : Level.SEVERE, "Create appeal failed", ex);
            return ResponseEntity.status(resolveStatus(ex)).build();
        }
    }

    @PutMapping("/{appealId}")
    @Operation(summary = "更新申诉记录")
    public ResponseEntity<AppealRecord> updateAppeal(@PathVariable Long appealId,
                                                     @RequestBody AppealRecord request,
                                                     @RequestHeader(value = "Idempotency-Key", required = false)
                                                     String idempotencyKey) {
        boolean useIdempotency = hasKey(idempotencyKey);
        try {
            request.setAppealId(appealId);
            AppealRecord updated = appealRecordService.updateAppeal(request, idempotencyKey);
            return ResponseEntity.ok(enrich(updated));
        } catch (com.tutict.finalassignmentcloud.reliability.IdempotencyReplayException ex) {
            return ResponseEntity.status(HttpStatus.ALREADY_REPORTED).build();
        } catch (com.tutict.finalassignmentcloud.reliability.IdempotencyConflictException ex) {
            return ResponseEntity.status(HttpStatus.CONFLICT).build();
        } catch (com.tutict.finalassignmentcloud.reliability.IdempotencyInProgressException ex) {
            return ResponseEntity.status(HttpStatus.CONFLICT).build();
        } catch (Exception ex) {
            if (useIdempotency && !IdempotencyOutcome.isControl(ex)) {
                appealRecordService.markHistoryFailure(idempotencyKey, ex.getMessage());
            }
            LOG.log(IdempotencyOutcome.isControl(ex) ? Level.INFO : Level.SEVERE, "Update appeal failed", ex);
            return ResponseEntity.status(resolveStatus(ex)).build();
        }
    }

    @DeleteMapping("/{appealId}")
    @Operation(summary = "删除申诉记录")
    public ResponseEntity<Void> deleteAppeal(@PathVariable Long appealId) {
        try {
            appealRecordService.deleteAppeal(appealId);
            return ResponseEntity.noContent().build();
        } catch (com.tutict.finalassignmentcloud.reliability.IdempotencyReplayException ex) {
            return ResponseEntity.status(HttpStatus.ALREADY_REPORTED).build();
        } catch (com.tutict.finalassignmentcloud.reliability.IdempotencyConflictException ex) {
            return ResponseEntity.status(HttpStatus.CONFLICT).build();
        } catch (com.tutict.finalassignmentcloud.reliability.IdempotencyInProgressException ex) {
            return ResponseEntity.status(HttpStatus.CONFLICT).build();
        } catch (Exception ex) {
            LOG.log(Level.WARNING, "Delete appeal failed", ex);
            return ResponseEntity.status(resolveStatus(ex)).build();
        }
    }

    @GetMapping("/page")
    @Operation(summary = "分页查询申诉并返回真实总数")
    public ResponseEntity<?> pageAppeals(@RequestParam(defaultValue = "1") int page,
                                        @RequestParam(defaultValue = "20") int size,
                                        @RequestParam(required = false) Long offenseId,
                                        @RequestParam(required = false) String processStatus,
                                        @RequestParam(required = false) String search) {
        var result = appealRecordService.pageAppeals(page, size, offenseId, null, processStatus, search);
        result.setRecords(enrich(result.getRecords()));
        return ResponseEntity.ok(Map.of("content", result.getRecords(), "total", result.getTotal(), "page", page, "size", size));
    }

    @GetMapping("/my")
    @RolesAllowed({"USER", "ADMIN", "APPEAL_REVIEWER", "SUPER_ADMIN"})
    @Operation(summary = "查询当前用户的申诉")
    public ResponseEntity<List<AppealRecord>> getMyAppeals(
            Authentication authentication,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        try {
            var profile = userProfileService.getCurrentUserProfile(authentication);
            if (profile.getDriverId() == null) {
                return ResponseEntity.ok(List.of());
            }
            return ResponseEntity.ok(enrich(appealRecordService.findByDriverId(profile.getDriverId(), page, size)));
        } catch (com.tutict.finalassignmentcloud.reliability.IdempotencyReplayException ex) {
            return ResponseEntity.status(HttpStatus.ALREADY_REPORTED).build();
        } catch (com.tutict.finalassignmentcloud.reliability.IdempotencyConflictException ex) {
            return ResponseEntity.status(HttpStatus.CONFLICT).build();
        } catch (com.tutict.finalassignmentcloud.reliability.IdempotencyInProgressException ex) {
            return ResponseEntity.status(HttpStatus.CONFLICT).build();
        } catch (Exception ex) {
            LOG.log(Level.WARNING, "List my appeals failed", ex);
            return ResponseEntity.status(resolveStatus(ex)).build();
        }
    }

    @GetMapping("/{appealId}")
    @Operation(summary = "查询申诉详情")
    public ResponseEntity<AppealRecord> getAppeal(@PathVariable Long appealId) {
        try {
            AppealRecord record = appealRecordService.getAppealById(appealId);
            return record == null ? ResponseEntity.notFound().build() : ResponseEntity.ok(enrich(record));
        } catch (com.tutict.finalassignmentcloud.reliability.IdempotencyReplayException ex) {
            return ResponseEntity.status(HttpStatus.ALREADY_REPORTED).build();
        } catch (com.tutict.finalassignmentcloud.reliability.IdempotencyConflictException ex) {
            return ResponseEntity.status(HttpStatus.CONFLICT).build();
        } catch (com.tutict.finalassignmentcloud.reliability.IdempotencyInProgressException ex) {
            return ResponseEntity.status(HttpStatus.CONFLICT).build();
        } catch (Exception ex) {
            LOG.log(Level.WARNING, "Get appeal failed", ex);
            return ResponseEntity.status(resolveStatus(ex)).build();
        }
    }

    @GetMapping
    @Operation(summary = "分页查询申诉记录")
    public ResponseEntity<List<AppealRecord>> listAppeals(@RequestParam(required = false) Long offenseId,
                                                          @RequestParam(defaultValue = "1") int page,
                                                          @RequestParam(defaultValue = "20") int size) {
        try {
            List<AppealRecord> records = offenseId == null
                    ? businessRecordViewService.listAppeals(page, size)
                    : enrich(appealRecordService.findByOffenseId(offenseId, page, size));
            return ResponseEntity.ok(records);
        } catch (com.tutict.finalassignmentcloud.reliability.IdempotencyReplayException ex) {
            return ResponseEntity.status(HttpStatus.ALREADY_REPORTED).build();
        } catch (com.tutict.finalassignmentcloud.reliability.IdempotencyConflictException ex) {
            return ResponseEntity.status(HttpStatus.CONFLICT).build();
        } catch (com.tutict.finalassignmentcloud.reliability.IdempotencyInProgressException ex) {
            return ResponseEntity.status(HttpStatus.CONFLICT).build();
        } catch (Exception ex) {
            LOG.log(Level.WARNING, "List appeals failed", ex);
            return ResponseEntity.status(resolveStatus(ex)).build();
        }
    }

    @GetMapping("/driver/{driverId}")
    @RolesAllowed({"SUPER_ADMIN", "ADMIN", "APPEAL_REVIEWER", "USER"})
    @Operation(summary = "Search appeals by driver")
    public ResponseEntity<List<AppealRecord>> listAppealsByDriver(@PathVariable Long driverId,
                                                                  @RequestParam(defaultValue = "1") int page,
                                                                  @RequestParam(defaultValue = "20") int size,
                                                                  Authentication authentication) {
        try {
            if (!driverAccessService.canAccessDriver(authentication, driverId, ELEVATED_ROLES)) {
                return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
            }
            return ResponseEntity.ok(enrich(appealRecordService.findByDriverId(driverId, page, size)));
        } catch (com.tutict.finalassignmentcloud.reliability.IdempotencyReplayException ex) {
            return ResponseEntity.status(HttpStatus.ALREADY_REPORTED).build();
        } catch (com.tutict.finalassignmentcloud.reliability.IdempotencyConflictException ex) {
            return ResponseEntity.status(HttpStatus.CONFLICT).build();
        } catch (com.tutict.finalassignmentcloud.reliability.IdempotencyInProgressException ex) {
            return ResponseEntity.status(HttpStatus.CONFLICT).build();
        } catch (Exception ex) {
            LOG.log(Level.WARNING, "List appeals by driver failed", ex);
            return ResponseEntity.status(resolveStatus(ex)).build();
        }
    }

    @GetMapping("/search/number/prefix")
    @Operation(summary = "Search appeals by number prefix")
    public ResponseEntity<List<AppealRecord>> searchByNumberPrefix(@RequestParam String appealNumber,
                                                                   @RequestParam(defaultValue = "1") int page,
                                                                   @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok(enrich(appealRecordService.searchByAppealNumberPrefix(appealNumber, page, size)));
    }

    @GetMapping("/search/number/fuzzy")
    @Operation(summary = "Search appeals by number fuzzy")
    public ResponseEntity<List<AppealRecord>> searchByNumberFuzzy(@RequestParam String appealNumber,
                                                                  @RequestParam(defaultValue = "1") int page,
                                                                  @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok(enrich(appealRecordService.searchByAppealNumberFuzzy(appealNumber, page, size)));
    }

    @GetMapping("/search/appellant/name/prefix")
    @Operation(summary = "Search appeals by appellant name prefix")
    public ResponseEntity<List<AppealRecord>> searchByAppellantNamePrefix(@RequestParam String appellantName,
                                                                          @RequestParam(defaultValue = "1") int page,
                                                                          @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok(enrich(appealRecordService.searchByAppellantNamePrefix(appellantName, page, size)));
    }

    @GetMapping("/search/appellant/name/fuzzy")
    @Operation(summary = "Search appeals by appellant name fuzzy")
    public ResponseEntity<List<AppealRecord>> searchByAppellantNameFuzzy(@RequestParam String appellantName,
                                                                         @RequestParam(defaultValue = "1") int page,
                                                                         @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok(enrich(appealRecordService.searchByAppellantNameFuzzy(appellantName, page, size)));
    }

    @GetMapping("/search/appellant/id-card")
    @Operation(summary = "Search appeals by appellant ID card")
    public ResponseEntity<List<AppealRecord>> searchByAppellantIdCard(@RequestParam String appellantIdCard,
                                                                      @RequestParam(defaultValue = "1") int page,
                                                                      @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok(enrich(appealRecordService.searchByAppellantIdCard(appellantIdCard, page, size)));
    }

    @GetMapping("/search/acceptance-status")
    @Operation(summary = "Search appeals by acceptance status")
    public ResponseEntity<List<AppealRecord>> searchByAcceptanceStatus(@RequestParam String acceptanceStatus,
                                                                       @RequestParam(defaultValue = "1") int page,
                                                                       @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok(enrich(appealRecordService.searchByAcceptanceStatus(acceptanceStatus, page, size)));
    }

    @GetMapping("/search/process-status")
    @Operation(summary = "Search appeals by process status")
    public ResponseEntity<List<AppealRecord>> searchByProcessStatus(@RequestParam String processStatus,
                                                                    @RequestParam(defaultValue = "1") int page,
                                                                    @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok(enrich(appealRecordService.searchByProcessStatus(processStatus, page, size)));
    }

    @GetMapping("/search/time-range")
    @Operation(summary = "Search appeals by appeal time range")
    public ResponseEntity<List<AppealRecord>> searchByTimeRange(@RequestParam String startTime,
                                                                @RequestParam String endTime,
                                                                @RequestParam(defaultValue = "1") int page,
                                                                @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok(enrich(appealRecordService.searchByAppealTimeRange(startTime, endTime, page, size)));
    }

    @GetMapping("/search/handler")
    @Operation(summary = "Search appeals by acceptance handler")
    public ResponseEntity<List<AppealRecord>> searchByHandler(@RequestParam String acceptanceHandler,
                                                              @RequestParam(defaultValue = "1") int page,
                                                              @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok(enrich(appealRecordService.searchByAcceptanceHandler(acceptanceHandler, page, size)));
    }

    @PostMapping("/{appealId}/reviews")
    @Operation(summary = "创建复核记录")
    public ResponseEntity<AppealReview> createReview(@PathVariable Long appealId,
                                                     @RequestBody AppealReview review,
                                                     @RequestHeader(value = "Idempotency-Key", required = false)
                                                     String idempotencyKey) {
        boolean useIdempotency = hasKey(idempotencyKey);
        try {
            review.setAppealId(appealId);
            if (useIdempotency) {
                appealReviewService.checkAndInsertIdempotency(idempotencyKey, review, "create");
            }
            AppealReview saved = appealReviewService.createReview(review);
            if (useIdempotency && saved.getReviewId() != null) {
                appealReviewService.markHistorySuccess(idempotencyKey, saved.getReviewId());
            }
            return ResponseEntity.status(HttpStatus.CREATED).body(saved);
        } catch (com.tutict.finalassignmentcloud.reliability.IdempotencyReplayException ex) {
            return ResponseEntity.status(HttpStatus.ALREADY_REPORTED).build();
        } catch (com.tutict.finalassignmentcloud.reliability.IdempotencyConflictException ex) {
            return ResponseEntity.status(HttpStatus.CONFLICT).build();
        } catch (com.tutict.finalassignmentcloud.reliability.IdempotencyInProgressException ex) {
            return ResponseEntity.status(HttpStatus.CONFLICT).build();
        } catch (Exception ex) {
            if (useIdempotency && !IdempotencyOutcome.isControl(ex)) {
                appealReviewService.markHistoryFailure(idempotencyKey, ex.getMessage());
            }
            LOG.log(IdempotencyOutcome.isControl(ex) ? Level.INFO : Level.SEVERE, "Create appeal review failed", ex);
            return ResponseEntity.status(resolveStatus(ex)).build();
        }
    }

    @PutMapping("/reviews/{reviewId}")
    @Operation(summary = "更新复核记录")
    public ResponseEntity<AppealReview> updateReview(@PathVariable Long reviewId,
                                                     @RequestBody AppealReview review,
                                                     @RequestHeader(value = "Idempotency-Key", required = false)
                                                     String idempotencyKey) {
        boolean useIdempotency = hasKey(idempotencyKey);
        try {
            review.setReviewId(reviewId);
            if (useIdempotency) {
                appealReviewService.checkAndInsertIdempotency(idempotencyKey, review, "update");
            }
            AppealReview updated = appealReviewService.updateReview(review);
            if (useIdempotency && updated.getReviewId() != null) {
                appealReviewService.markHistorySuccess(idempotencyKey, updated.getReviewId());
            }
            return ResponseEntity.ok(updated);
        } catch (com.tutict.finalassignmentcloud.reliability.IdempotencyReplayException ex) {
            return ResponseEntity.status(HttpStatus.ALREADY_REPORTED).build();
        } catch (com.tutict.finalassignmentcloud.reliability.IdempotencyConflictException ex) {
            return ResponseEntity.status(HttpStatus.CONFLICT).build();
        } catch (com.tutict.finalassignmentcloud.reliability.IdempotencyInProgressException ex) {
            return ResponseEntity.status(HttpStatus.CONFLICT).build();
        } catch (Exception ex) {
            if (useIdempotency && !IdempotencyOutcome.isControl(ex)) {
                appealReviewService.markHistoryFailure(idempotencyKey, ex.getMessage());
            }
            LOG.log(IdempotencyOutcome.isControl(ex) ? Level.INFO : Level.SEVERE, "Update appeal review failed", ex);
            return ResponseEntity.status(resolveStatus(ex)).build();
        }
    }

    @DeleteMapping("/reviews/{reviewId}")
    @Operation(summary = "删除复核记录")
    public ResponseEntity<Void> deleteReview(@PathVariable Long reviewId) {
        try {
            appealReviewService.deleteReview(reviewId);
            return ResponseEntity.noContent().build();
        } catch (com.tutict.finalassignmentcloud.reliability.IdempotencyReplayException ex) {
            return ResponseEntity.status(HttpStatus.ALREADY_REPORTED).build();
        } catch (com.tutict.finalassignmentcloud.reliability.IdempotencyConflictException ex) {
            return ResponseEntity.status(HttpStatus.CONFLICT).build();
        } catch (com.tutict.finalassignmentcloud.reliability.IdempotencyInProgressException ex) {
            return ResponseEntity.status(HttpStatus.CONFLICT).build();
        } catch (Exception ex) {
            LOG.log(Level.WARNING, "Delete appeal review failed", ex);
            return ResponseEntity.status(resolveStatus(ex)).build();
        }
    }

    @GetMapping("/reviews/{reviewId}")
    @Operation(summary = "查询复核详情")
    public ResponseEntity<AppealReview> getReview(@PathVariable Long reviewId) {
        try {
            AppealReview review = appealReviewService.findById(reviewId);
            return review == null ? ResponseEntity.notFound().build() : ResponseEntity.ok(review);
        } catch (com.tutict.finalassignmentcloud.reliability.IdempotencyReplayException ex) {
            return ResponseEntity.status(HttpStatus.ALREADY_REPORTED).build();
        } catch (com.tutict.finalassignmentcloud.reliability.IdempotencyConflictException ex) {
            return ResponseEntity.status(HttpStatus.CONFLICT).build();
        } catch (com.tutict.finalassignmentcloud.reliability.IdempotencyInProgressException ex) {
            return ResponseEntity.status(HttpStatus.CONFLICT).build();
        } catch (Exception ex) {
            LOG.log(Level.WARNING, "Get appeal review failed", ex);
            return ResponseEntity.status(resolveStatus(ex)).build();
        }
    }

    @GetMapping("/reviews")
    @Operation(summary = "查询全部复核记录")
    public ResponseEntity<List<AppealReview>> listReviews() {
        try {
            return ResponseEntity.ok(appealReviewService.findAll());
        } catch (com.tutict.finalassignmentcloud.reliability.IdempotencyReplayException ex) {
            return ResponseEntity.status(HttpStatus.ALREADY_REPORTED).build();
        } catch (com.tutict.finalassignmentcloud.reliability.IdempotencyConflictException ex) {
            return ResponseEntity.status(HttpStatus.CONFLICT).build();
        } catch (com.tutict.finalassignmentcloud.reliability.IdempotencyInProgressException ex) {
            return ResponseEntity.status(HttpStatus.CONFLICT).build();
        } catch (Exception ex) {
            LOG.log(Level.WARNING, "List appeal reviews failed", ex);
            return ResponseEntity.status(resolveStatus(ex)).build();
        }
    }

    @GetMapping("/reviews/search/reviewer")
    @Operation(summary = "Search appeal reviews by reviewer")
    public ResponseEntity<List<AppealReview>> searchReviewsByReviewer(@RequestParam String reviewer,
                                                                      @RequestParam(defaultValue = "1") int page,
                                                                      @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok(appealReviewService.searchByReviewer(reviewer, page, size));
    }

    @GetMapping("/reviews/search/reviewer-dept")
    @Operation(summary = "Search appeal reviews by reviewer department")
    public ResponseEntity<List<AppealReview>> searchReviewsByReviewerDept(@RequestParam String reviewerDept,
                                                                          @RequestParam(defaultValue = "1") int page,
                                                                          @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok(appealReviewService.searchByReviewerDept(reviewerDept, page, size));
    }

    @GetMapping("/reviews/search/time-range")
    @Operation(summary = "Search appeal reviews by review time range")
    public ResponseEntity<List<AppealReview>> searchReviewsByTimeRange(@RequestParam String startTime,
                                                                       @RequestParam String endTime,
                                                                       @RequestParam(defaultValue = "1") int page,
                                                                       @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok(appealReviewService.searchByReviewTimeRange(startTime, endTime, page, size));
    }

    @GetMapping("/reviews/count")
    @Operation(summary = "按复核级别统计数据")
    public ResponseEntity<Map<String, Object>> countReviews(@RequestParam("level") String reviewLevel) {
        try {
            long total = appealReviewService.countByReviewLevel(reviewLevel);
            return ResponseEntity.ok(Map.of("reviewLevel", reviewLevel, "count", total));
        } catch (com.tutict.finalassignmentcloud.reliability.IdempotencyReplayException ex) {
            return ResponseEntity.status(HttpStatus.ALREADY_REPORTED).build();
        } catch (com.tutict.finalassignmentcloud.reliability.IdempotencyConflictException ex) {
            return ResponseEntity.status(HttpStatus.CONFLICT).build();
        } catch (com.tutict.finalassignmentcloud.reliability.IdempotencyInProgressException ex) {
            return ResponseEntity.status(HttpStatus.CONFLICT).build();
        } catch (Exception ex) {
            LOG.log(Level.WARNING, "Count appeal reviews failed", ex);
            return ResponseEntity.status(resolveStatus(ex)).build();
        }
    }

    private boolean hasKey(String value) {
        return value != null && !value.isBlank();
    }

    private AppealRecord enrich(AppealRecord record) {
        return businessRecordViewService.enrichAppeal(record);
    }

    private List<AppealRecord> enrich(List<AppealRecord> records) {
        return businessRecordViewService.enrichAppeals(records);
    }

    private HttpStatus resolveStatus(Exception ex) {
        if (ex instanceof org.springframework.security.access.AccessDeniedException) return HttpStatus.FORBIDDEN;
        if (ex instanceof IdempotencyReplayException) {
            return HttpStatus.ALREADY_REPORTED;
        }
        if (ex instanceof IdempotencyConflictException || ex instanceof IdempotencyInProgressException) {
            return HttpStatus.CONFLICT;
        }
        if (ex instanceof DependencyUnavailableException) {
            return HttpStatus.SERVICE_UNAVAILABLE;
        }
        return (ex instanceof IllegalArgumentException || ex instanceof IllegalStateException)
                ? HttpStatus.BAD_REQUEST
                : HttpStatus.INTERNAL_SERVER_ERROR;
    }
}
