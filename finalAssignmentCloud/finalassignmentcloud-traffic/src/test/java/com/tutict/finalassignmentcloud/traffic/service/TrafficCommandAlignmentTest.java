package com.tutict.finalassignmentcloud.traffic.service;

import com.tutict.finalassignmentcloud.entity.*;
import com.tutict.finalassignmentcloud.traffic.controller.AppealManagementController;
import com.tutict.finalassignmentcloud.traffic.mapper.*;
import com.tutict.finalassignmentcloud.traffic.repository.*;
import com.tutict.finalassignmentcloud.traffic.realtime.BusinessEventPublisher;
import com.tutict.finalassignmentcloud.config.jackson.ObjectMapperConfig;
import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.kafka.core.KafkaTemplate;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Arrays;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class TrafficCommandAlignmentTest {
    @Test void frontendAppealPageRouteExists() {
        assertTrue(Arrays.stream(AppealManagementController.class.getDeclaredMethods()).anyMatch(method -> {
            GetMapping mapping = method.getAnnotation(GetMapping.class);
            return mapping != null && Arrays.asList(mapping.value()).contains("/page");
        }));
    }
    @Test void calendarDateSerializesAsIsoString() throws Exception {
        DriverInformation driver = new DriverInformation(); driver.setBirthdate(LocalDate.of(2000, 1, 2));
        var mapper = new ObjectMapperConfig().objectMapper();
        assertEquals("2000-01-02", mapper.readTree(mapper.writeValueAsString(driver)).get("birthdate").asText());
    }
    @Test void createCannotInjectReviewedState() {
        AppealRecordMapper mapper = mock(AppealRecordMapper.class);
        AppealRecordService service = new AppealRecordService(mapper, mock(SysRequestHistoryMapper.class),
                mock(AppealRecordSearchRepository.class), mock(BusinessEventPublisher.class));
        OffenseRecordMapper offenses = mock(OffenseRecordMapper.class);
        OffenseRecord offense = new OffenseRecord(); offense.setDriverId(2L);
        when(offenses.selectOne(any())).thenReturn(offense);
        when(offenses.update(isNull(), any())).thenReturn(1);
        org.springframework.test.util.ReflectionTestUtils.setField(service, "offenseRecordMapper", offenses);
        AppealRecord request = new AppealRecord(); request.setOffenseId(1L); request.setProcessStatus("Approved");
        request.setAcceptanceStatus("Accepted"); request.setProcessHandler("forged");
        service.createAppeal(request);
        assertEquals("Unprocessed", request.getProcessStatus());
        assertEquals("Pending", request.getAcceptanceStatus()); assertNull(request.getProcessHandler());
    }
    @Test void negativePaymentIsRejectedBeforeInsert() {
        PaymentRecordMapper mapper = mock(PaymentRecordMapper.class);
        PaymentRecordService service = new PaymentRecordService(mapper, mock(SysRequestHistoryMapper.class),
                mock(PaymentRecordSearchRepository.class), mock(KafkaTemplate.class),
                new ObjectMapperConfig().objectMapper(), mock(BusinessEventPublisher.class), mock(ObjectProvider.class));
        PaymentRecord payment = new PaymentRecord(); payment.setFineId(1L); payment.setPaymentAmount(new BigDecimal("-1"));
        assertThrows(IllegalArgumentException.class, () -> service.createPaymentRecord(payment));
        verifyNoInteractions(mapper);
    }
}
