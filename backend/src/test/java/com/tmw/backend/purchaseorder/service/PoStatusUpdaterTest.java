package com.tmw.backend.purchaseorder.service;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.tmw.backend.allocation.api.CapacitySnapshot;
import com.tmw.backend.purchaseorder.PoStatus;
import com.tmw.backend.allocation.api.PoLineCapacity;
import com.tmw.backend.purchaseorder.entity.PurchaseOrderLine;

class PoStatusUpdaterTest {

    @Test
    @DisplayName("PoStatusUpdater: chuyển đổi đúng OPEN -> PARTIALLY_INVOICED -> FULLY_INVOICED theo hạn mức phân bổ")
    void determineTargetStatus_transitionsAccurately() {
        UUID line1Id = UUID.randomUUID();
        UUID line2Id = UUID.randomUUID();

        PurchaseOrderLine line1 = new PurchaseOrderLine(
                1, "ITEM-01", "Sản phẩm 1",
                new BigDecimal("100"), new BigDecimal("10000"), new BigDecimal("0.10")
        );
        ReflectionTestUtils.setField(line1, "id", line1Id);

        PurchaseOrderLine line2 = new PurchaseOrderLine(
                2, "ITEM-02", "Sản phẩm 2",
                new BigDecimal("50"), new BigDecimal("20000"), new BigDecimal("0.10")
        );
        ReflectionTestUtils.setField(line2, "id", line2Id);

        List<PurchaseOrderLine> lines = List.of(line1, line2);

        PoLineCapacity cap1 = new PoLineCapacity(line1Id, new BigDecimal("100"), new BigDecimal("1000000"));
        PoLineCapacity cap2 = new PoLineCapacity(line2Id, new BigDecimal("50"), new BigDecimal("1000000"));

        // 1. Chưa phân bổ -> OPEN
        assertThat(PoStatusUpdater.determineTargetStatus(
                lines, Map.of(line1Id, cap1.toSnapshot(), line2Id, cap2.toSnapshot())
        )).isEqualTo(PoStatus.OPEN);

        // 2. Chỉ giữ chỗ (reserved) chưa confirm -> vẫn là OPEN
        cap1.reserve(new BigDecimal("100"), new BigDecimal("1000000"));
        assertThat(PoStatusUpdater.determineTargetStatus(
                lines, Map.of(line1Id, cap1.toSnapshot(), line2Id, cap2.toSnapshot())
        )).isEqualTo(PoStatus.OPEN);

        // 3. Xác nhận đủ line 1 (100/100), line 2 chưa có (0/50) -> PARTIALLY_INVOICED
        cap1.confirm(new BigDecimal("100"), new BigDecimal("1000000"));
        assertThat(PoStatusUpdater.determineTargetStatus(
                lines, Map.of(line1Id, cap1.toSnapshot(), line2Id, cap2.toSnapshot())
        )).isEqualTo(PoStatus.PARTIALLY_INVOICED);

        // 4. Xác nhận đủ nốt line 2 (50/50) -> FULLY_INVOICED
        cap2.reserve(new BigDecimal("50"), new BigDecimal("1000000"));
        cap2.confirm(new BigDecimal("50"), new BigDecimal("1000000"));
        assertThat(PoStatusUpdater.determineTargetStatus(
                lines, Map.of(line1Id, cap1.toSnapshot(), line2Id, cap2.toSnapshot())
        )).isEqualTo(PoStatus.FULLY_INVOICED);
    }
}