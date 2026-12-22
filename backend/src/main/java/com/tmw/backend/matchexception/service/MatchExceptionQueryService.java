package com.tmw.backend.matchexception.service;

import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.tmw.backend.matchexception.api.ExceptionStatus;
import com.tmw.backend.matchexception.api.ExceptionType;
import com.tmw.backend.matchexception.api.MatchExceptionQueryApi;
import com.tmw.backend.matchexception.entity.MatchException;
import com.tmw.backend.matchexception.repository.MatchExceptionRepository;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class MatchExceptionQueryService implements MatchExceptionQueryApi {

    private final MatchExceptionRepository matchExceptionRepository;

    @Override
    @Transactional(readOnly = true)
    public List<ExceptionType> findTypesByInvoiceIdAndStatus(UUID invoiceId, ExceptionStatus status) {
        if (invoiceId == null || status == null) {
            return List.of();
        }
        return matchExceptionRepository.findAllByInvoiceIdAndStatus(invoiceId, status).stream()
                .map(MatchException::getExceptionType)
                .toList();
    }
}