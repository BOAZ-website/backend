package com.boaz.backend.support;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;

/**
 * 테스트에서 "오늘"을 바꿔 가며 쓰는 Asia/Seoul 시계. {@link Config}를 {@code @Import}하면 {@link Clock} 빈으로 들어간다.
 */
public class MutableClock extends Clock {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    private Instant instant = Instant.now();

    /** 그 날짜 정오(Asia/Seoul)로 맞춘다. */
    public void setToday(LocalDate date) {
        setNow(date.atTime(12, 0));
    }

    public void setNow(LocalDateTime dateTime) {
        this.instant = dateTime.atZone(SEOUL).toInstant();
    }

    @Override
    public ZoneId getZone() {
        return SEOUL;
    }

    @Override
    public Clock withZone(ZoneId zone) {
        return Clock.fixed(instant, zone);
    }

    @Override
    public Instant instant() {
        return instant;
    }

    @TestConfiguration
    public static class Config {

        @Bean
        public MutableClock clock() {
            return new MutableClock();
        }
    }
}
