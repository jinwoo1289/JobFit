package com.jinwoo.jobfit.domain.instant.controller;

import com.jinwoo.jobfit.domain.instant.dto.InstantEvaluationRequest;
import com.jinwoo.jobfit.domain.instant.dto.InstantEvaluationResponse;
import com.jinwoo.jobfit.domain.instant.service.InstantEvaluationService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/instant-evaluations")
@RequiredArgsConstructor
public class InstantEvaluationController {

    private final InstantEvaluationService instantEvaluationService;

    // 로그인 없이 누구나 호출할 수 있다. 호출 상한은 IP당·서비스 전체 일일 횟수로 건다.
    @PostMapping
    public ResponseEntity<InstantEvaluationResponse> evaluate(@Valid @RequestBody InstantEvaluationRequest request,
                                                              HttpServletRequest httpRequest) {
        return ResponseEntity.ok(instantEvaluationService.evaluate(request, ClientIpResolver.resolve(httpRequest)));
    }
}
