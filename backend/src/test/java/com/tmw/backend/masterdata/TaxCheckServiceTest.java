package com.tmw.backend.masterdata;

import com.tmw.backend.masterdata.api.TaxCheckApi.LineVat;
import com.tmw.backend.masterdata.entity.Supplier;
import com.tmw.backend.masterdata.repository.SupplierRepository;
import com.tmw.backend.masterdata.service.TaxCheckService;
import com.tmw.backend.masterdata.service.TaxCrossChecker;
import com.tmw.backend.matchexception.api.CreateMatchExceptionCommand;
import com.tmw.backend.matchexception.api.ExceptionFactoryService;
import com.tmw.backend.matchexception.api.ExceptionType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TaxCheckServiceTest {

    private static final UUID SUPPLIER_ID = UUID.randomUUID();
    private static final UUID INVOICE_ID = UUID.randomUUID();
    private static final UUID INV_LINE = UUID.randomUUID();
    private static final UUID PO_LINE = UUID.randomUUID();

    @Mock
    private SupplierRepository supplierRepository;
    @Mock
    private ExceptionFactoryService exceptionFactoryService;

    private TaxCheckService service;

    @BeforeEach
    void setUp() {
        service = new TaxCheckService(supplierRepository, new TaxCrossChecker(), exceptionFactoryService);
    }

    private void supplierWithTax(String taxCode) {
        Supplier s = new Supplier("SUP-T", "NCC thử", taxCode, null);
        when(supplierRepository.findById(SUPPLIER_ID)).thenReturn(Optional.of(s));
    }

    private List<CreateMatchExceptionCommand> captured() {
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<CreateMatchExceptionCommand>> c = ArgumentCaptor.forClass(List.class);
        verify(exceptionFactoryService).createBatchIdempotent(c.capture());
        return c.getValue();
    }

    @Test
    void noExceptionWhenTaxMatches() {
        supplierWithTax("0104128565");
        var result = service.checkAndRecord(INVOICE_ID, null, SUPPLIER_ID, "0104128565",
                List.of(new LineVat(INV_LINE, PO_LINE, new BigDecimal("0.1000"), new BigDecimal("0.10"))));
        assertThat(result).isEmpty();
        verify(exceptionFactoryService, never()).createBatchIdempotent(any());
    }

    // cột: MST hóa đơn, thuế suất HĐ, thuế suất PO, loại ngoại lệ kỳ vọng (số lượng)
    @ParameterizedTest(name = "[{index}] mst={0} hd={1} po={2}")
    @CsvSource({
            "0104128565, 0.1000, 0.0800, 0, 1",   // sai thuế suất
            "0104128566, 0.1000, 0.1000, 1, 0",   // sai MST
            "0104128566, 0.1000, 0.0800, 1, 1",   // sai cả hai
            "0104128565, 0.0800, 0.0800, 0, 0",   // thuế suất 8% khớp
    })
    void scenarios(String invoiceTax, String invVat, String poVat, int expectCode, int expectRate) {
        supplierWithTax("0104128565");
        if (expectCode + expectRate == 0) {
            assertThat(service.checkAndRecord(INVOICE_ID, null, SUPPLIER_ID, invoiceTax,
                    List.of(new LineVat(INV_LINE, PO_LINE, new BigDecimal(invVat), new BigDecimal(poVat))))).isEmpty();
            return;
        }
        service.checkAndRecord(INVOICE_ID, null, SUPPLIER_ID, invoiceTax,
                List.of(new LineVat(INV_LINE, PO_LINE, new BigDecimal(invVat), new BigDecimal(poVat))));
        List<CreateMatchExceptionCommand> cmds = captured();
        assertThat(cmds.stream().filter(c -> c.exceptionType() == ExceptionType.TAX_CODE_MISMATCH).count())
                .isEqualTo(expectCode);
        assertThat(cmds.stream().filter(c -> c.exceptionType() == ExceptionType.TAX_RATE_MISMATCH).count())
                .isEqualTo(expectRate);
    }

    @Test
    void rateMismatchCommandCarriesLineAndExpectedActual() {
        supplierWithTax("0104128565");
        service.checkAndRecord(INVOICE_ID, null, SUPPLIER_ID, "0104128565",
                List.of(new LineVat(INV_LINE, PO_LINE, new BigDecimal("0.1000"), new BigDecimal("0.0800"))));
        CreateMatchExceptionCommand cmd = captured().get(0);
        assertThat(cmd.invoiceLineId()).isEqualTo(INV_LINE);
        assertThat(cmd.poLineId()).isEqualTo(PO_LINE);
        assertThat(cmd.details()).containsEntry("expected_value", "0.0800").containsEntry("actual_value", "0.1000");
    }
}
