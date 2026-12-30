package com.tutict.finalassignmentbackend.mapper.payment;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.tutict.finalassignmentbackend.entity.payment.PaymentRecord;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface PaymentRecordMapper extends BaseMapper<PaymentRecord> {
    @Update("""
            UPDATE payment_record SET deleted_at=CURRENT_TIMESTAMP, version=COALESCE(version,0)+1
            WHERE payment_id=#{observed.paymentId}
              AND fine_id <=> #{observed.fineId}
              AND version <=> #{observed.version}
              AND deleted_at IS NULL
            """)
    int deleteObservedPayment(@Param("observed") PaymentRecord observed);
}
