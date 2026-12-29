package com.boaz.backend.global.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3ClientBuilder;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

@Configuration
public class S3Config {

    @Value("${spring.cloud.aws.region.static}")
    private String region;

    @Value("${spring.cloud.aws.credentials.access-key:}")
    private String accessKey;

    @Value("${spring.cloud.aws.credentials.secret-key:}")
    private String secretKey;

    @Bean
    public S3Client s3Client() {
        S3ClientBuilder builder = S3Client.builder()
                .region(Region.of(region));

        AwsCredentialsProvider credentialsProvider = staticCredentialsProvider();
        if (credentialsProvider != null) {
            builder.credentialsProvider(credentialsProvider);
        }

        return builder.build();
    }

    // 비공개 객체의 임시 조회 URL 발급용. 지역·자격증명은 s3Client와 같다.
    // 이 빈이 있으면 spring-cloud-aws 자동 설정의 S3Presigner는 만들어지지 않는다.
    @Bean
    public S3Presigner s3Presigner() {
        S3Presigner.Builder builder = S3Presigner.builder()
                .region(Region.of(region));

        AwsCredentialsProvider credentialsProvider = staticCredentialsProvider();
        if (credentialsProvider != null) {
            builder.credentialsProvider(credentialsProvider);
        }

        return builder.build();
    }

    // access-key·secret-key가 둘 다 있으면 고정 자격증명, 둘 다 비었으면 null(SDK 기본 자격증명 체인을 쓴다)
    private AwsCredentialsProvider staticCredentialsProvider() {
        boolean hasAccessKey = !accessKey.isBlank();
        boolean hasSecretKey = !secretKey.isBlank();

        if (hasAccessKey != hasSecretKey) {
            throw new IllegalStateException("AWS 자격증명 설정 오류: access-key와 secret-key는 둘 다 설정하거나 둘 다 비워야 합니다.");
        }

        if (!hasAccessKey) {
            return null;
        }
        return StaticCredentialsProvider.create(AwsBasicCredentials.create(accessKey, secretKey));
    }
}
