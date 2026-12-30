package com.jinwoo.jobfit.domain.evaluation.service;

import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import com.jinwoo.jobfit.domain.evaluation.vo.JobRequirementExtraction;

/**
 * EC2, S3 같은 AWS 하위 서비스를 AWS 하나로 합친다. 프로필에는 보통 "AWS"로 적어 하위 서비스 이름과는 일치하지 않기 때문이다.
 * - Lambda, Glue, SNS(소셜 미디어)처럼 다른 뜻도 있는 이름은 "AWS"·"Amazon"이 붙었을 때만 합친다.
 * - OpenSearch, DynamoDB, Aurora, Redshift는 따로 보유할 수 있는 제품이라 합치지 않는다.
 * - 목록마다 AWS는 하나만 남기고, 필수(택1 포함)에 있으면 우대에서는 뺀다.
 */
class AwsServiceMerger {

    static final String AWS = "AWS";

    private static final String SERVICES =
            "EC2|S3|RDS|ECS|EKS|SQS|Kinesis|ElastiCache|CloudFront|MWAA|MediaConvert|Cognito|CloudWatch|Fargate"
                    + "|(?:Elastic\\s+)?Beanstalk";
    private static final String AMBIGUOUS_SERVICES = "Lambda|Glue|Athena|Batch|Step\\s+Functions|SNS";
    private static final String NAME = "(?:(?:AWS|Amazon)[\\s-]+)?(?:" + SERVICES + ")"
            + "|(?:AWS|Amazon)[\\s-]+(?:" + AMBIGUOUS_SERVICES + ")"
            + "|Amazon\\s+Web\\s+Services|AWS";
    private static final Pattern WHOLE_NAME = Pattern.compile(NAME, Pattern.CASE_INSENSITIVE);

    /** 공고 원문에서 AWS나 하위 서비스 이름을 찾는다. RequiredLevelCorrector가 합쳐진 "AWS"의 근거를 찾을 때 쓴다. */
    static final Pattern AWS_TERM = Pattern.compile(
            "(?<![A-Za-z0-9])(?:" + NAME + ")(?![A-Za-z0-9])", Pattern.CASE_INSENSITIVE);

    JobRequirementExtraction merge(JobRequirementExtraction extraction) {
        List<String> required = mergeNames(extraction.requiredSkills());
        List<List<String>> anyOf = extraction.requiredAnyOf().stream().map(AwsServiceMerger::mergeNames).toList();
        boolean awsRequired = Stream.concat(required.stream(), anyOf.stream().flatMap(List::stream)).anyMatch(AWS::equals);
        List<String> preferred = mergeNames(extraction.preferredSkills()).stream()
                .filter(skill -> !(awsRequired && skill.equals(AWS)))
                .toList();
        return new JobRequirementExtraction(
                required,
                anyOf,
                preferred,
                extraction.minYears(),
                extraction.maxYears(),
                extraction.newGraduateAllowed(),
                extraction.requiredCertificates(),
                extraction.preferredCertificates(),
                extraction.jobCategory()
        );
    }

    private static List<String> mergeNames(List<String> skills) {
        List<String> renamed = skills.stream()
                .map(skill -> WHOLE_NAME.matcher(skill.strip()).matches() ? AWS : skill)
                .toList();
        int first = renamed.indexOf(AWS);
        return Stream.concat(
                renamed.stream().limit(first + 1L),
                renamed.stream().skip(first + 1L).filter(skill -> !skill.equals(AWS))).toList();
    }
}
