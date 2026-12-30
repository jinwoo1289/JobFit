package com.jinwoo.jobfit.domain.evaluation.service;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.jinwoo.jobfit.domain.evaluation.vo.JobRequirementExtraction;

import static org.assertj.core.api.Assertions.assertThat;

class AwsServiceMergerTest {

    private final AwsServiceMerger merger = new AwsServiceMerger();

    @ParameterizedTest
    @ValueSource(strings = {
            "EC2", "S3", "RDS", "ECS", "EKS", "SQS", "Kinesis", "ElastiCache", "CloudFront", "MWAA", "MediaConvert",
            "Cognito", "CloudWatch", "Fargate", "Elastic Beanstalk", "Beanstalk",
            "ec2", " S3 ", "AWS EC2", "Amazon SQS", "amazon rds", "AWS-S3", "Amazon Web Services", "aws",
            "AWS Lambda", "AWS Glue", "Amazon Athena", "AWS Batch", "AWS Step Functions", "AWS SNS", "Amazon SNS"
    })
    void merge_awsService_becomesAws(String skill) {
        assertMerged(extraction(List.of(), List.of(), List.of("Java", skill)),
                extraction(List.of(), List.of(), List.of("Java", "AWS")));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            // 다른 뜻도 있는 이름은 "AWS"·"Amazon"이 붙었을 때만 합친다.
            "Lambda", "Glue", "Athena", "Batch", "Step Functions", "SNS", "SNS 운영",
            // 따로 보유할 수 있는 제품
            "OpenSearch", "Amazon OpenSearch", "DynamoDB", "Aurora", "Amazon Redshift",
            "Spring Batch", "S3Proxy", "Amazon Linux", "MinIO S3", "AWS 자격증"
    })
    void merge_otherName_keepsAsIs(String skill) {
        JobRequirementExtraction original = extraction(List.of(skill), List.of(), List.of("Java"));

        assertMerged(original, original);
    }

    @Test
    void merge_severalServices_keepsOneAtFirstPosition() {
        assertMerged(extraction(List.of("Java", "EC2", "Go", "AWS", "S3"), List.of(), List.of("Redis", "Amazon SQS", "EKS")),
                extraction(List.of("Java", "AWS", "Go"), List.of(), List.of("Redis")));
    }

    @Test
    void merge_inRequiredAndPreferred_keepsRequiredOnly() {
        assertMerged(extraction(List.of("EC2"), List.of(), List.of("AWS", "Kafka")),
                extraction(List.of("AWS"), List.of(), List.of("Kafka")));
    }

    @Test
    void merge_inGroupAndPreferred_keepsGroupOnly() {
        assertMerged(extraction(List.of(), List.of(List.of("EC2", "GCP")), List.of("S3", "Kafka")),
                extraction(List.of(), List.of(List.of("AWS", "GCP")), List.of("Kafka")));
    }

    // AWS가 아닌 기술의 중복은 이 클래스가 다루지 않는다.
    @Test
    void merge_otherDuplicates_untouched() {
        JobRequirementExtraction original = extraction(List.of("Java"), List.of(), List.of("Java"));

        assertMerged(original, original);
    }

    private void assertMerged(JobRequirementExtraction original, JobRequirementExtraction expected) {
        assertThat(merger.merge(original)).isEqualTo(expected);
        assertThat(merger.merge(expected)).isEqualTo(expected);
    }

    private static JobRequirementExtraction extraction(List<String> required, List<List<String>> anyOf, List<String> preferred) {
        return new JobRequirementExtraction(required, anyOf, preferred, 1, 5, true, List.of(), List.of("AWS SAA"), null);
    }
}
