package com.tmw.backend.matchexception.api;

import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public interface ExceptionFactoryService {

    MatchExceptionDto createOrGetOpen(CreateMatchExceptionCommand command);

    List<MatchExceptionDto> createBatchIdempotent(List<CreateMatchExceptionCommand> commands);

    List<MatchExceptionDto> findOpenByInvoiceId(UUID invoiceId);

    int autoCloseOpenExceptions(UUID invoiceId, UUID actorId, String reason);

    int autoCloseOpenExceptions(
            UUID invoiceId,
            UUID actorId,
            String reason,
            Set<ExceptionType> closableTypes
    );

    /** Đóng (WAIVED) đúng các ngoại lệ đang OPEN trong danh sách, bỏ qua ngoại lệ đã đóng. */
    int waiveOpenExceptions(Collection<UUID> exceptionIds, UUID actorId, String reason);

    int dismissOpenExceptionsByMatchId(UUID matchId, String reason);
}