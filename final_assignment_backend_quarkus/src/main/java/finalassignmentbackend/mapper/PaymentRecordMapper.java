package finalassignmentbackend.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import finalassignmentbackend.entity.PaymentRecord;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface PaymentRecordMapper extends BaseMapper<PaymentRecord> {
    @org.apache.ibatis.annotations.Update("UPDATE payment_record SET payment_status=#{status},version=version+1,updated_at=CURRENT_TIMESTAMP WHERE payment_id=#{original.paymentId} AND version=#{original.version} AND payment_status <=> #{original.paymentStatus} AND deleted_at IS NULL")
    int updateStatusFrom(@org.apache.ibatis.annotations.Param("original") PaymentRecord original, @org.apache.ibatis.annotations.Param("status") String status);
}

