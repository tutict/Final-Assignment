package com.tutict.finalassignmentcloud.traffic.service;
import com.tutict.finalassignmentcloud.entity.*;
import com.tutict.finalassignmentcloud.traffic.mapper.*;
import com.tutict.finalassignmentcloud.traffic.repository.*;
import com.tutict.finalassignmentcloud.traffic.realtime.BusinessEventPublisher;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.*;
import java.math.BigDecimal;
import java.util.List;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.junit.jupiter.api.Assertions.*;
class PaymentAfterCommitTest {
    @Test void projectionFailureDoesNotTurnCommittedWriteIntoFailureOrSuppressNotification() {
        var mapper=mock(PaymentRecordMapper.class);var fineMapper=mock(FineRecordMapper.class);
        var fineIndex=mock(FineRecordSearchRepository.class);var payments=mock(PaymentRecordSearchRepository.class);
        var events=mock(BusinessEventPublisher.class);
        var service=new PaymentRecordService(mapper,mock(SysRequestHistoryMapper.class),payments,
                mock(org.springframework.kafka.core.KafkaTemplate.class),new com.tutict.finalassignmentcloud.config.jackson.ObjectMapperConfig().objectMapper(),
                events,mock(ObjectProvider.class));
        FineRecord fine=new FineRecord();fine.setFineId(1L);fine.setDriverId(2L);fine.setTotalAmount(new BigDecimal("100"));
        when(fineMapper.selectOne(any())).thenReturn(fine);when(fineMapper.update(isNull(),any())).thenReturn(1);
        when(mapper.selectList(any())).thenReturn(List.of());
        var driverMapper=mock(DriverInformationMapper.class);var userClient=mock(com.tutict.finalassignmentcloud.traffic.client.UserClient.class);
        DriverInformation driver=new DriverInformation();driver.setAuthUserId(3L);when(driverMapper.selectById(2L)).thenReturn(driver);
        SysUser user=new SysUser();user.setUsername("owner");
        when(userClient.getById(3L)).thenReturn(com.tutict.finalassignmentcloud.dto.internal.InternalUserProfile.fromEntity(user));
        ReflectionTestUtils.setField(service,"fineRecordMapper",fineMapper);ReflectionTestUtils.setField(service,"fineSearchRepository",fineIndex);
        ReflectionTestUtils.setField(service,"driverInformationMapper",driverMapper);ReflectionTestUtils.setField(service,"userClient",userClient);
        doThrow(new IllegalStateException("index unavailable")).when(fineIndex).save(any());
        PaymentRecord payment=new PaymentRecord();payment.setFineId(1L);payment.setPaymentAmount(BigDecimal.TEN);
        assertDoesNotThrow(()->new TransactionTemplate(new Tx()).execute(status->service.createPaymentRecord(payment)));
        verify(mapper).insert(payment);verify(payments).save(any());verify(events).publish(eq("owner"),any());
    }
    static class Tx extends AbstractPlatformTransactionManager {
        protected Object doGetTransaction(){return new Object();}
        protected void doBegin(Object tx,TransactionDefinition def){}
        protected void doCommit(DefaultTransactionStatus status){}
        protected void doRollback(DefaultTransactionStatus status){}
    }
}
