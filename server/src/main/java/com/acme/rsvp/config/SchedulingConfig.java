package com.acme.rsvp.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Turns on timed jobs (the treasurers' morning summary of receipts waiting for review). */
@Configuration
@EnableScheduling
public class SchedulingConfig {
}
