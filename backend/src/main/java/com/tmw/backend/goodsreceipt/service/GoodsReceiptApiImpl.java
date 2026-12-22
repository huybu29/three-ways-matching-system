package com.tmw.backend.goodsreceipt.service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.tmw.backend.goodsreceipt.api.GoodsReceiptApi;
import com.tmw.backend.goodsreceipt.api.GoodsReceiptLineInfo;
import com.tmw.backend.goodsreceipt.entity.GoodsReceipt;
import com.tmw.backend.goodsreceipt.entity.GoodsReceiptLine;
import com.tmw.backend.goodsreceipt.repository.GoodsReceiptRepository;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class GoodsReceiptApiImpl implements GoodsReceiptApi {

    private final GoodsReceiptRepository goodsReceiptRepository;

    @Override
    @Transactional(readOnly = true)
    public List<GoodsReceiptLineInfo> findLinesByPurchaseOrderIds(Collection<UUID> purchaseOrderIds) {
        if (purchaseOrderIds == null || purchaseOrderIds.isEmpty()) {
            return List.of();
        }

        Set<UUID> distinctPoIds = new LinkedHashSet<>();
        for (UUID poId : purchaseOrderIds) {
            if (poId != null) {
                distinctPoIds.add(poId);
            }
        }
        if (distinctPoIds.isEmpty()) {
            return List.of();
        }

        List<GoodsReceiptLineInfo> results = new ArrayList<>();
        for (UUID poId : distinctPoIds) {
            List<GoodsReceipt> grns = goodsReceiptRepository.findAllByPurchaseOrderId(poId);
            for (GoodsReceipt grn : grns) {
                for (GoodsReceiptLine line : grn.getLines()) {
                    if (Objects.nonNull(line)) {
                        results.add(new GoodsReceiptLineInfo(
                                line.getId(),
                                grn.getId(),
                                grn.getPurchaseOrderId(),
                                line.getPoLineId(),
                                line.getReceivedQty()
                        ));
                    }
                }
            }
        }
        return results;
    }
}