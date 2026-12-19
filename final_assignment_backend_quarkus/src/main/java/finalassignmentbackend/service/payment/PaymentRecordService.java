package finalassignmentbackend.service.payment;

import finalassignmentbackend.reliability.PaymentOptimisticLockException;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import finalassignmentbackend.entity.FineRecord;
import finalassignmentbackend.entity.PaymentRecord;
import finalassignmentbackend.mapper.FineRecordMapper;
import finalassignmentbackend.mapper.PaymentRecordMapper;
import io.quarkus.runtime.annotations.RegisterForReflection;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Objects;
import java.util.logging.Level;
import java.util.logging.Logger;

@ApplicationScoped
@RegisterForReflection
public class PaymentRecordService {

    private static final Logger log = Logger.getLogger(PaymentRecordService.class.getName());

    @Inject
    PaymentRecordMapper paymentRecordMapper;

    @Inject
    FineRecordMapper fineRecordMapper;

    @Transactional

    public PaymentRecord createPaymentRecord(PaymentRecord record) {
        validateRecord(record);
        paymentRecordMapper.insert(record);
        return record;
    }

    @Transactional

    public PaymentRecord updatePaymentRecord(PaymentRecord record) {
        validateRecordId(record);
        updateOrConflict(record);
        return record;
    }

    @Transactional

    public void deletePaymentRecord(Long paymentId) {
        validateRecordId(paymentId);
        int rows = paymentRecordMapper.deleteById(paymentId);
        if (rows == 0) {
            throw new IllegalStateException("Payment record not found: " + paymentId);
        }
    }

    public PaymentRecord findById(Long paymentId) {
        validateRecordId(paymentId);
        return paymentRecordMapper.selectById(paymentId);
    }

    public List<PaymentRecord> findAll() {
        return paymentRecordMapper.selectList(null);
    }

    public List<PaymentRecord> findByFineId(Long fineId, int page, int size) {
        if (fineId == null || fineId <= 0) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<PaymentRecord> wrapper = new QueryWrapper<>();
        wrapper.eq("fine_id", fineId)
                .orderByDesc("payment_time");
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<PaymentRecord> findByDriverId(Long driverId, int page, int size) {
        if (driverId == null || driverId <= 0) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<PaymentRecord> wrapper = new QueryWrapper<>();
        wrapper.eq("driver_id", driverId)
                .orderByDesc("payment_time");
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<PaymentRecord> searchByPayerIdCard(String idCard, int page, int size) {
        if (isBlank(idCard)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<PaymentRecord> wrapper = new QueryWrapper<>();
        wrapper.likeRight("payer_id_card", idCard)
                .orderByDesc("payment_time");
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<PaymentRecord> searchByPaymentStatus(String status, int page, int size) {
        if (isBlank(status)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<PaymentRecord> wrapper = new QueryWrapper<>();
        wrapper.eq("payment_status", status)
                .orderByDesc("payment_time");
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<PaymentRecord> searchByTransactionId(String transactionId, int page, int size) {
        if (isBlank(transactionId)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<PaymentRecord> wrapper = new QueryWrapper<>();
        wrapper.eq("transaction_id", transactionId)
                .orderByDesc("payment_time");
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<PaymentRecord> searchByPaymentNumber(String paymentNumber, int page, int size) {
        if (isBlank(paymentNumber)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<PaymentRecord> wrapper = new QueryWrapper<>();
        wrapper.likeRight("payment_number", paymentNumber)
                .orderByDesc("payment_time");
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<PaymentRecord> searchByPayerName(String payerName, int page, int size) {
        if (isBlank(payerName)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<PaymentRecord> wrapper = new QueryWrapper<>();
        wrapper.likeRight("payer_name", payerName)
                .orderByDesc("payment_time");
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<PaymentRecord> searchByPaymentMethod(String paymentMethod, int page, int size) {
        if (isBlank(paymentMethod)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<PaymentRecord> wrapper = new QueryWrapper<>();
        wrapper.eq("payment_method", paymentMethod)
                .orderByDesc("payment_time");
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<PaymentRecord> searchByPaymentChannel(String paymentChannel, int page, int size) {
        if (isBlank(paymentChannel)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<PaymentRecord> wrapper = new QueryWrapper<>();
        wrapper.eq("payment_channel", paymentChannel)
                .orderByDesc("payment_time");
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<PaymentRecord> searchByPaymentTimeRange(String startTime, String endTime, int page, int size) {
        validatePagination(page, size);
        LocalDateTime start = parseDateTime(startTime, "startTime");
        LocalDateTime end = parseDateTime(endTime, "endTime");
        if (start == null || end == null) {
            return List.of();
        }
        QueryWrapper<PaymentRecord> wrapper = new QueryWrapper<>();
        wrapper.between("payment_time", start, end)
                .orderByDesc("payment_time");
        return fetchFromDatabase(wrapper, page, size);
    }

    @Transactional

    public PaymentRecord updatePaymentStatus(Long paymentId, String status) {
        validateRecordId(paymentId);
        PaymentRecord record = paymentRecordMapper.selectById(paymentId);
        if (record == null) {
            throw new IllegalStateException("Payment record not found: " + paymentId);
        }
        return updatePaymentStatusFrom(record, status);
    }

    @Transactional
    public PaymentRecord updatePaymentStatusFrom(PaymentRecord original, String status) {
        if (original == null || original.getVersion() == null) throw new IllegalArgumentException("Payment snapshot version is required");
        if (paymentRecordMapper.updateStatusFrom(original, status) != 1) throw new PaymentOptimisticLockException("Payment changed after the workflow snapshot");
        original.setPaymentStatus(status);
        original.setVersion(original.getVersion() + 1);
        original.setUpdatedAt(LocalDateTime.now());
        return original;
    }

    private void updateOrConflict(PaymentRecord record) {
        Integer expected = record.getVersion();
        if (expected == null) {
            PaymentRecord original = paymentRecordMapper.selectById(record.getPaymentId());
            if (original == null) throw new IllegalStateException("Payment record not found");
            record.setVersion(original.getVersion());
        }
        int rows = paymentRecordMapper.updateById(record);
        if (rows > 0) {
            return;
        }
        if (paymentRecordMapper.selectById(record.getPaymentId()) == null) {
            throw new IllegalStateException("Payment record not found: " + record.getPaymentId());
        }
        throw new PaymentOptimisticLockException("Payment record was updated concurrently; refresh and retry");
    }

    private List<PaymentRecord> fetchFromDatabase(QueryWrapper<PaymentRecord> wrapper, int page, int size) {
        Page<PaymentRecord> mpPage = new Page<>(Math.max(page, 1), Math.max(size, 1));
        paymentRecordMapper.selectPage(mpPage, wrapper);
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

    private void validateRecord(PaymentRecord record) {
        if (record == null) {
            throw new IllegalArgumentException("Payment record must not be null");
        }
        if (record.getFineId() == null) {
            throw new IllegalArgumentException("Fine ID is required");
        }
        if (record.getPaymentTime() == null) {
            record.setPaymentTime(LocalDateTime.now());
        }
        if (record.getPaymentStatus() == null || record.getPaymentStatus().isBlank()) {
            record.setPaymentStatus("Pending");
        }
        FineRecord fine = fineRecordMapper.selectById(record.getFineId());
        if (fine != null) {
            if (record.getDriverId() == null) {
                record.setDriverId(fine.getDriverId());
            } else if (fine.getDriverId() != null && !Objects.equals(record.getDriverId(), fine.getDriverId())) {
                throw new IllegalArgumentException("Payment driver does not match fine owner");
            }
        }
    }

    private void validateRecordId(PaymentRecord record) {
        validateRecord(record);
        validateRecordId(record.getPaymentId());
    }

    private void validateRecordId(Long paymentId) {
        if (paymentId == null || paymentId <= 0) {
            throw new IllegalArgumentException("Invalid payment ID: " + paymentId);
        }
    }

    private boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

}
