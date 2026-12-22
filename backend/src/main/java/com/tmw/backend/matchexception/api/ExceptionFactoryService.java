package com.tmw.backend.matchexception.api;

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

    int dismissOpenExceptionsByMatchId(UUID matchId, String reason);
}