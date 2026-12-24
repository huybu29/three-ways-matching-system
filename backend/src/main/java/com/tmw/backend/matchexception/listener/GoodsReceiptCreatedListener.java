package com.tmw.backend.matchexception.listener;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.tmw.backend.goodsreceipt.api.GoodsReceiptCreatedEvent;
import com.tmw.backend.matchexception.entity.MatchException;
import com.tmw.backend.matchexception.repository.MatchExceptionRepository;

import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class GoodsReceiptCreatedListener {

    private final MatchExceptionRepository matchExceptionRepository;

    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void onGoodsReceiptCreated(GoodsReceiptCreatedEvent event) {
        if (event == null || event.poLineIds() == null || event.poLineIds().isEmpty()) {
            return;
        }
        List<MatchException> openExceptions =
                matchExceptionRepository.findOpenGrnRelatedByPoLineIds(event.poLineIds());

        for (MatchException ex : openExceptions) {
            Map<String, Object> nextDetails = ex.getDetails() == null
                    ? new LinkedHashMap<>()
                    : new LinkedHashMap<>(ex.getDetails());
            nextDetails.put("rematch_recommended", true);
            nextDetails.put("latest_grn_id", event.goodsReceiptId().toString());
            nextDetails.put("rematch_recommended_at", event.receivedAt().toString());
            ex.refreshOpenContext(ex.getMatchId(), ex.getMessage(), nextDetails);
        }
        if (!openExceptions.isEmpty()) {
            matchExceptionRepository.saveAll(openExceptions);
        }
    }
}