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

    @Inject finalassignmentbackend.service.business.BusinessEvents businessEvents;
    @Inject PaymentEventPublisher paymentEvents;

    @Transactional
    public PaymentRecord createPaymentRecord(PaymentRecord record,String key) {
        PaymentRecord saved=createPaymentRecord(record);
        paymentEvents.sendCreate(key,saved);
        return saved;
    }

    @Transactional

    public PaymentRecord createPaymentRecord(PaymentRecord record) {
        if(record==null)throw new IllegalArgumentException("Payment request is required");
        lockFines(record.getFineId(),record.getFineId());
        validateRecord(record);
        record.setVersion(0);
        paymentRecordMapper.insert(record);
        reconcileFine(record.getFineId());
        return record;
    }

    @Transactional

    public PaymentRecord updatePaymentRecord(PaymentRecord record) {
        if(record==null)throw new IllegalArgumentException("Payment patch is required");
        validateRecordId(record.getPaymentId());
        PaymentRecord observed=requirePayment(record.getPaymentId());
        Long target=record.getFineId()==null?observed.getFineId():record.getFineId();
        lockFines(observed.getFineId(),target);
        PaymentRecord current=paymentRecordMapper.selectForUpdate(record.getPaymentId());
        if(current==null || !Objects.equals(current.getFineId(),observed.getFineId()))throw new PaymentOptimisticLockException("Payment ownership changed");
        Integer expected=record.getVersion()==null?observed.getVersion():record.getVersion();
        if(!Objects.equals(current.getVersion(),expected))throw new PaymentOptimisticLockException("Payment changed after the edit snapshot");
        Long previous=current.getFineId();
        FineRecord targetFine=fineRecordMapper.selectForUpdate(target);
        if(record.getDriverId()!=null && !Objects.equals(record.getDriverId(),targetFine.getDriverId()))throw new IllegalArgumentException("Payment driver does not match fine owner");
        if(!Objects.equals(previous,target) || current.getDriverId()==null)current.setDriverId(targetFine.getDriverId());
        merge(current,record);validateRecord(current);
        writeObserved(current,expected,previous);
        reconcileFine(previous);if(!Objects.equals(previous,current.getFineId()))reconcileFine(current.getFineId());
        return paymentRecordMapper.selectById(current.getPaymentId());
    }

    @Transactional

    public void deletePaymentRecord(Long paymentId) {
        validateRecordId(paymentId);
        PaymentRecord observed=requirePayment(paymentId);
        lockFines(observed.getFineId(),observed.getFineId());
        var condition=new QueryWrapper<PaymentRecord>().eq("payment_id",paymentId).eq("fine_id",observed.getFineId())
                .eq(observed.getVersion()!=null,"version",observed.getVersion()).isNull(observed.getVersion()==null,"version");
        if(paymentRecordMapper.delete(condition)!=1)throw new PaymentOptimisticLockException("Payment changed before deletion");
        reconcileFine(observed.getFineId());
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
        if (original == null) throw new IllegalArgumentException("Payment snapshot is required");
        PaymentRecord patch=new PaymentRecord();patch.setPaymentId(original.getPaymentId());patch.setVersion(original.getVersion());patch.setFineId(original.getFineId());
        patch.setPaymentStatus(normalizeStatus(status));
        // A NULL historical version is an observed condition, not an omitted client version.
        lockFines(original.getFineId(),original.getFineId());
        PaymentRecord current=paymentRecordMapper.selectForUpdate(original.getPaymentId());
        if(current==null || !Objects.equals(current.getVersion(),original.getVersion()) || !Objects.equals(current.getFineId(),original.getFineId())
                || !Objects.equals(current.getPaymentStatus(),original.getPaymentStatus()))throw new PaymentOptimisticLockException("Payment changed after the workflow snapshot");
        current.setPaymentStatus(patch.getPaymentStatus());writeObserved(current,original.getVersion(),original.getFineId());
        reconcileFine(current.getFineId());return current;
    }

    private PaymentRecord requirePayment(Long id) {
        PaymentRecord record=paymentRecordMapper.selectById(id);
        if(record==null)throw new jakarta.ws.rs.NotFoundException("Payment not found");
        return record;
    }

    private void lockFines(Long first,Long second) {
        if(first==null || second==null)throw new IllegalArgumentException("Fine ID is required");
        for(Long id:java.util.stream.Stream.of(first,second).distinct().sorted().toList())
            if(fineRecordMapper.selectForUpdate(id)==null)throw new jakarta.ws.rs.NotFoundException("Fine not found");
    }

    private void merge(PaymentRecord current,PaymentRecord patch) {
        if(patch.getFineId()!=null)current.setFineId(patch.getFineId());
        if(patch.getPaymentNumber()!=null)current.setPaymentNumber(patch.getPaymentNumber());
        if(patch.getPaymentAmount()!=null)current.setPaymentAmount(patch.getPaymentAmount());
        if(patch.getPaymentMethod()!=null)current.setPaymentMethod(patch.getPaymentMethod());
        if(patch.getPaymentTime()!=null)current.setPaymentTime(patch.getPaymentTime());
        if(patch.getPaymentChannel()!=null)current.setPaymentChannel(patch.getPaymentChannel());
        if(patch.getPayerName()!=null)current.setPayerName(patch.getPayerName());
        if(patch.getPayerIdCard()!=null)current.setPayerIdCard(patch.getPayerIdCard());
        if(patch.getPayerContact()!=null)current.setPayerContact(patch.getPayerContact());
        if(patch.getBankName()!=null)current.setBankName(patch.getBankName());
        if(patch.getBankAccount()!=null)current.setBankAccount(patch.getBankAccount());
        if(patch.getTransactionId()!=null)current.setTransactionId(patch.getTransactionId());
        if(patch.getReceiptNumber()!=null)current.setReceiptNumber(patch.getReceiptNumber());
        if(patch.getReceiptUrl()!=null)current.setReceiptUrl(patch.getReceiptUrl());
        if(patch.getPaymentStatus()!=null)current.setPaymentStatus(patch.getPaymentStatus());
        if(patch.getRefundAmount()!=null)current.setRefundAmount(patch.getRefundAmount());
        if(patch.getRefundTime()!=null)current.setRefundTime(patch.getRefundTime());
        if(patch.getRemarks()!=null)current.setRemarks(patch.getRemarks());
    }

    private void writeObserved(PaymentRecord record,Integer expected,Long previousFine) {
        int next=Math.addExact(expected==null?0:expected,1);
        record.setUpdatedAt(LocalDateTime.now());
        var update=new com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<PaymentRecord>()
                .eq("payment_id",record.getPaymentId()).eq("fine_id",previousFine)
                .eq(expected!=null,"version",expected).isNull(expected==null,"version")
                .set("version",next).set("updated_at",record.getUpdatedAt())
                .set("fine_id",record.getFineId())
                .set("payment_number",record.getPaymentNumber())
                .set("payment_amount",record.getPaymentAmount())
                .set("payment_method",record.getPaymentMethod())
                .set("payment_time",record.getPaymentTime())
                .set("payment_channel",record.getPaymentChannel())
                .set("payer_name",record.getPayerName())
                .set("payer_id_card",record.getPayerIdCard())
                .set("payer_contact",record.getPayerContact())
                .set("bank_name",record.getBankName())
                .set("bank_account",record.getBankAccount())
                .set("transaction_id",record.getTransactionId())
                .set("receipt_number",record.getReceiptNumber())
                .set("receipt_url",record.getReceiptUrl())
                .set("payment_status",record.getPaymentStatus())
                .set("refund_amount",record.getRefundAmount())
                .set("refund_time",record.getRefundTime())
                .set("remarks",record.getRemarks())
                .set("driver_id",record.getDriverId());
        if(paymentRecordMapper.update(null,update)!=1)throw new PaymentOptimisticLockException("Payment changed after the snapshot");
        record.setVersion(next);
    }

    private void reconcileFine(Long id) {
        FineRecord fine=fineRecordMapper.selectForUpdate(id);
        if(fine==null)throw new jakarta.ws.rs.NotFoundException("Fine not found");
        var query=new QueryWrapper<PaymentRecord>().eq("fine_id",id).in("payment_status",List.of("Success","Refunded","Paid","Partial")).last("FOR UPDATE");
        java.math.BigDecimal paid=java.math.BigDecimal.ZERO;
        for(PaymentRecord payment:paymentRecordMapper.selectList(query)) {
            java.math.BigDecimal amount=payment.getPaymentAmount()==null?java.math.BigDecimal.ZERO:payment.getPaymentAmount();
            java.math.BigDecimal refund=payment.getRefundAmount()==null?java.math.BigDecimal.ZERO:payment.getRefundAmount();
            if("Refunded".equals(payment.getPaymentStatus()) && refund.signum()==0)continue;
            paid=paid.add(amount.subtract(refund).max(java.math.BigDecimal.ZERO));
        }
        java.math.BigDecimal total=fine.getTotalAmount()==null?fine.getFineAmount():fine.getTotalAmount();
        if(total==null)throw new IllegalStateException("Fine total is missing");
        java.math.BigDecimal unpaid=total.subtract(paid).max(java.math.BigDecimal.ZERO);
        boolean waived="Waived".equals(fine.getPaymentStatus());
        String status=waived?"Waived":paid.signum()==0?"Unpaid":unpaid.signum()==0?"Paid":"Partial";
        fineRecordMapper.update(null,new com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<FineRecord>().eq("fine_id",id)
                .set("paid_amount",paid).set("unpaid_amount",waived?java.math.BigDecimal.ZERO:unpaid).set("payment_status",status));
        businessEvents.forDriver(fine.getDriverId(),java.util.Map.of("type","PAYMENT_STATUS_CHANGED","paymentId",0L,"fineId",id,
                "newStatus",status,"settlementStatus",status,"updatedAt",LocalDateTime.now().toString()));
    }

    public void normalizeRequest(PaymentRecord record,boolean create) {
        if(record==null)throw new IllegalArgumentException("Payment request is required");
        if(create || record.getPaymentStatus()!=null)record.setPaymentStatus(normalizeStatus(record.getPaymentStatus()));
        if(record.getPaymentMethod()!=null)record.setPaymentMethod(switch(record.getPaymentMethod().trim()) {
            case "现金" -> "Cash";case "银行卡" -> "BankCard";case "支付宝" -> "Alipay";case "微信" -> "WeChat";case "银行转账" -> "BankTransfer";case "其他" -> "Other";
            case "Cash","BankCard","Alipay","WeChat","BankTransfer","Other" -> record.getPaymentMethod().trim();
            default -> throw new IllegalArgumentException("Invalid payment method");
        });
    }

    private static String normalizeStatus(String status) {
        if(status==null || status.isBlank())return "Pending";
        return switch(status.trim()) {
            case "Paid","Partial" -> "Success";case "Unpaid","Overdue" -> "Pending";
            case "Pending","Success","Failed","Refunded","Cancelled" -> status.trim();
            case "Waived" -> throw new IllegalArgumentException("Fine waiver is a settlement operation");
            default -> throw new IllegalArgumentException("Invalid payment status");
        };
    }

    @Inject finalassignmentbackend.service.statemachine.StateMachineService states;
    @Transactional
    public PaymentRecord processEvent(Long id,finalassignmentbackend.config.statemachine.events.PaymentEvent event) {
        PaymentRecord original=requirePayment(id);
        var current=finalassignmentbackend.config.statemachine.states.PaymentState.fromCode(original.getPaymentStatus());
        if(current==null)current="Success".equals(original.getPaymentStatus())?finalassignmentbackend.config.statemachine.states.PaymentState.PAID:finalassignmentbackend.config.statemachine.states.PaymentState.UNPAID;
        if(!states.canTransitionPaymentState(current,event))throw new PaymentOptimisticLockException("Payment transition rejected");
        return updatePaymentStatusFrom(original,states.processPaymentState(id,current,event).getCode());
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
        normalizeRequest(record,true);
        java.math.BigDecimal amount=record.getPaymentAmount(),refund=record.getRefundAmount();
        if(amount==null || amount.signum()<0 || amount.compareTo(new java.math.BigDecimal("100000"))>0 || amount.stripTrailingZeros().scale()>2)
            throw new IllegalArgumentException("Payment amount must be 0..100000 with at most two decimals");
        if(refund!=null && (refund.signum()<0 || refund.compareTo(amount)>0 || refund.stripTrailingZeros().scale()>2))
            throw new IllegalArgumentException("Refund must be between zero and the payment amount");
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
