package com.mountain.for_mountain.domain.leave.service;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class LeaveMailSenderTest {
    @Test
    void copiesPresidentOnRequestMail() {
        JavaMailSender transport = mock(JavaMailSender.class);
        new LeaveMailSender(transport).send("leader@example.com", "president@example.com", "request", "body");
        var captor = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(transport).send(captor.capture());
        assertThat(captor.getValue().getTo()).containsExactly("leader@example.com");
        assertThat(captor.getValue().getCc()).containsExactly("president@example.com");
    }

    @Test
    void avoidsDuplicateCopyWhenPresidentIsAlreadyRecipient() {
        JavaMailSender transport = mock(JavaMailSender.class);
        new LeaveMailSender(transport).send("president@example.com", "PRESIDENT@example.com", "request", "body");
        var captor = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(transport).send(captor.capture());
        assertThat(captor.getValue().getCc()).isNullOrEmpty();
    }
}
