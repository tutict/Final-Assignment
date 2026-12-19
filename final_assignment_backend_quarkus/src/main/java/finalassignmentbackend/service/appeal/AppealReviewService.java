package finalassignmentbackend.service.appeal;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import finalassignmentbackend.entity.AppealReview;
import finalassignmentbackend.mapper.AppealReviewMapper;
import io.quarkus.runtime.annotations.RegisterForReflection;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;

@ApplicationScoped
@RegisterForReflection
public class AppealReviewService {

    private static final Logger log = Logger.getLogger(AppealReviewService.class.getName());

    @Inject
    AppealReviewMapper appealReviewMapper;

    @Transactional

    public AppealReview createReview(AppealReview review) {
        validateReview(review);
        appealReviewMapper.insert(review);
        return review;
    }

    @Transactional

    public AppealReview updateReview(AppealReview review) {
        validateReviewId(review);
        int rows = appealReviewMapper.updateById(review);
        if (rows == 0) {
            throw new IllegalStateException("Appeal review not found: " + review.getReviewId());
        }
        return review;
    }

    @Transactional

    public void deleteReview(Long reviewId) {
        validateReviewId(reviewId);
        int rows = appealReviewMapper.deleteById(reviewId);
        if (rows == 0) {
            throw new IllegalStateException("Appeal review not found: " + reviewId);
        }
    }

    public AppealReview findById(Long reviewId) {
        validateReviewId(reviewId);
        return appealReviewMapper.selectById(reviewId);
    }

    public List<AppealReview> findAll() {
        return appealReviewMapper.selectList(null);
    }

    public List<AppealReview> searchByReviewer(String reviewer, int page, int size) {
        if (isBlank(reviewer)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<AppealReview> wrapper = new QueryWrapper<>();
        wrapper.likeRight("reviewer", reviewer)
                .orderByDesc("review_time");
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<AppealReview> searchByReviewerDept(String reviewerDept, int page, int size) {
        if (isBlank(reviewerDept)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<AppealReview> wrapper = new QueryWrapper<>();
        wrapper.likeRight("reviewer_dept", reviewerDept)
                .orderByDesc("review_time");
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<AppealReview> searchByReviewTimeRange(String startTime, String endTime, int page, int size) {
        validatePagination(page, size);
        LocalDateTime start = parseDateTime(startTime, "startTime");
        LocalDateTime end = parseDateTime(endTime, "endTime");
        if (start == null || end == null) {
            return List.of();
        }
        QueryWrapper<AppealReview> wrapper = new QueryWrapper<>();
        wrapper.between("review_time", start, end)
                .orderByDesc("review_time");
        return fetchFromDatabase(wrapper, page, size);
    }

    public long countByReviewLevel(String reviewLevel) {
        if (isBlank(reviewLevel)) {
            return 0L;
        }
        QueryWrapper<AppealReview> wrapper = new QueryWrapper<>();
        wrapper.eq("review_level", reviewLevel);
        return appealReviewMapper.selectCount(wrapper);
    }

    private List<AppealReview> fetchFromDatabase(QueryWrapper<AppealReview> wrapper, int page, int size) {
        Page<AppealReview> mpPage = new Page<>(Math.max(page, 1), Math.max(size, 1));
        appealReviewMapper.selectPage(mpPage, wrapper);
        return mpPage.getRecords();
    }

    private void validatePagination(int page, int size) {
        if (page < 1 || size < 1) {
            throw new IllegalArgumentException("Page must be >= 1 and size must be >= 1");
        }
    }

    private LocalDateTime parseDateTime(String value, String fieldName) {
        if (isBlank(value)) {
            return null;
        }
        try {
            return LocalDateTime.parse(value);
        } catch (DateTimeParseException ex) {
            log.log(Level.WARNING, "Failed to parse " + fieldName + ": " + value, ex);
            return null;
        }
    }

    private void validateReview(AppealReview review) {
        if (review == null) {
            throw new IllegalArgumentException("Appeal review cannot be null");
        }
        if (review.getAppealId() == null) {
            throw new IllegalArgumentException("Appeal ID is required");
        }
    }

    private void validateReviewId(AppealReview review) {
        validateReview(review);
        validateReviewId(review.getReviewId());
    }

    private void validateReviewId(Long reviewId) {
        if (reviewId == null || reviewId <= 0) {
            throw new IllegalArgumentException("Invalid review ID: " + reviewId);
        }
    }

    private boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

}
