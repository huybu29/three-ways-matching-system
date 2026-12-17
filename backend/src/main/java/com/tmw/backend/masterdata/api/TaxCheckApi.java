package com.tmw.backend.masterdata.api;

import com.tmw.backend.matchexception.api.MatchExceptionDto;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * Bước kiểm tra chéo thuế trong luồng đối chiếu (BE-5 gọi sau khi ghép dòng).
 * Kết quả sai lệch được ghi thành MatchException qua ExceptionFactoryService (chống trùng ngoại lệ OPEN).
 */
public interface TaxCheckApi {

    record LineVat(UUID invoiceLineId, UUID poLineId, BigDecimal invoiceVatRate, BigDecimal poVatRate) {
    }

    /**
     * @param invoiceTaxCode MST của nhà cung cấp ghi trên hóa đơn
     * @return các ngoại lệ đã tạo hoặc đã có sẵn (rỗng nếu thuế khớp hoàn toàn)
     */
    List<MatchExceptionDto> checkAndRecord(
            UUID invoiceId,
            UUID matchId,
            UUID supplierId,
            String invoiceTaxCode,
            List<LineVat> lines
    );
}
