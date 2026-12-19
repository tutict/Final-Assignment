package finalassignmentbackend.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import finalassignmentbackend.entity.SysRequestHistory;
import lombok.Data;

/** Editable ordinary progress fields. Ledger metadata is never client writable. */
@Data
@com.fasterxml.jackson.annotation.JsonIgnoreProperties({"id","createdAt","updatedAt","deletedAt","submitTime","username","appealId","deductionId","driverId","fineId","vehicleId","offenseId"})
public class ProgressWriteRequest {
    private String idempotencyKey;
    private String requestMethod;
    private String requestUrl;
    private String requestParams;
    private String businessType;
    private Long businessId;
    private String businessStatus;
    private Long userId;
    private String requestIp;
    private String title;
    private String status;
    private String details;

    @JsonAnySetter
    public void rejectUnknown(String field, Object value) {
        throw new IllegalArgumentException("Progress field is not writable: " + field);
    }

    public SysRequestHistory toHistory() {
        String label=compatible(businessType,title,"businessType/title");
        if(label!=null&&(label.length()>50||label.toUpperCase(java.util.Locale.ROOT).matches(".*_(CREATE|UPDATE|DELETE|STATUS|REGISTER)")))
            throw new IllegalArgumentException("Operation businessType is not ordinary progress");
        SysRequestHistory value = new SysRequestHistory();
        value.setIdempotencyKey(idempotencyKey);
        value.setRequestMethod(requestMethod);
        value.setRequestUrl(requestUrl);
        value.setRequestParams(compatible(requestParams,details,"requestParams/details"));
        value.setBusinessType(label);
        value.setBusinessId(businessId);
        value.setBusinessStatus(compatible(businessStatus,status,"businessStatus/status"));
        value.setUserId(userId);
        value.setRequestIp(requestIp);
        return value;
    }
    private String compatible(String primary,String alias,String name) {
        if(primary!=null&&alias!=null&&!primary.equals(alias))throw new IllegalArgumentException("Conflicting "+name);
        return primary!=null?primary:alias;
    }
}
