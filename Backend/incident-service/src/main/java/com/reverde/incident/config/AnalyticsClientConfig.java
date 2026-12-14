package com.reverde.incident.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.client.loadbalancer.LoadBalanced;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/** HTTP client for the Python analytics-service, resolved by name through Eureka and load balanced. */
@Configuration
public class AnalyticsClientConfig {
    @Bean
    @LoadBalanced
    RestClient.Builder analyticsRestClientBuilder(
            @Value("${reverde.analytics.connect-timeout-ms:2000}") int connectTimeout,
            @Value("${reverde.analytics.read-timeout-ms:10000}") int readTimeout) {
        // The model needs more time than a database lookup, so reads wait longer than the 3s used for Forest.
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(connectTimeout);
        factory.setReadTimeout(readTimeout);
        return RestClient.builder().requestFactory(factory);
    }
}
