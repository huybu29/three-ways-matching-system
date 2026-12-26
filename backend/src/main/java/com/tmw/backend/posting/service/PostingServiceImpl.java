package com.tmw.backend.posting.service;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.tmw.backend.allocation.api.CapacityAllocationService;
import com.tmw.backend.common.error.BusinessException;
import com.tmw.backend.common.error.ErrorCode;
import com.tmw.backend.common.etag.IfMatchContext;
import com.tmw.backend.invoice.api.InvoiceApi;
import com.tmw.backend.invoice.api.InvoiceInfo;
import com.tmw.backend.invoice.api.InvoiceStatus;
import com.tmw.backend.matching.api.MatchLifecycleApi;
import com.tmw.backend.matching.api.MatchProposal;
import com.tmw.backend.matching.api.MatchStatus;
import com.tmw.backend.posting.api.ActorPrincipal;
import com.tmw.backend.posting.api.PostMatchCommand;
import com.tmw.backend.posting.api.PostingService;
import com.tmw.backend.posting.dto.PostingResultResponse;
import com.tmw.backend.posting.entity.JournalEntry;
import com.tmw.backend.posting.entity.PostingResult;
import com.tmw.backend.posting.mapper.JournalEntryMapper;
import com.tmw.backend.posting.repository.JournalEntryRepository;
import com.tmw.backend.posting.sod.SoDGuard;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class PostingServiceImpl implements PostingService {

    private static final DateTimeFormatter YM_FMT = DateTimeFormatter.ofPattern("yyyyMM");

    private final MatchLifecycleApi matchLifecycleApi;
    private final InvoiceApi invoiceApi;
    private final CapacityAllocationService capacityAllocationService;
    private final JournalEntryRepository journalEntryRepository;
    private final JournalEntryMapper journalEntryMapper;
    private final SoDGuard soDGuard;

    @PersistenceContext
    private EntityManager entityManager;

    @Override
    @Transactional
    public PostingResult postMatch(PostMatchCommand command) {
        PostedBundle bundle = executePost(command);
        return journalEntryMapper.toPostingResult(bundle.entry(), MatchStatus.POSTED, InvoiceStatus.POSTED);
    }

    @Transactional
    public PostingResultResponse postMatchWithResponse(PostMatchCommand command) {
        PostedBundle bundle = executePost(command);
        return PostingResultResponse.of(bundle.entry(), bundle.postedMatch());
    }

    private PostedBundle executePost(PostMatchCommand command) {
        if (command == null || command.matchId() == null || command.posterId() == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Thiếu matchId hoặc posterId khi hạch toán");
        }

        MatchProposal current = matchLifecycleApi.getMatch(command.matchId());
        IfMatchContext.verifyVersion(current.version());

        if (current.status() != MatchStatus.APPROVED) {
            throw new BusinessException(
                    ErrorCode.INVALID_STATE_TRANSITION,
                    "Chỉ được hạch toán Match đã APPROVED, hiện tại: " + current.status()
            );
        }

        // Gọi SoDGuard.checkPost: chặn cả proposedBy lẫn approvedBy
        soDGuard.checkPost(current, new ActorPrincipal(command.posterId(), null, Set.of()));

        if (journalEntryRepository.findByMatchId(current.id()).isPresent()) {
            throw new BusinessException(
                    ErrorCode.INVALID_STATE_TRANSITION,
                    "Match đã được tạo bút toán kế toán trước đó: " + current.id()
            );
        }

        InvoiceInfo invoice = invoiceApi.findById(current.invoiceId())
                .orElseThrow(() -> new BusinessException(
                        ErrorCode.RESOURCE_NOT_FOUND,
                        "Không tìm thấy hóa đơn: " + current.invoiceId()
                ));

        // Bút toán lấy invoice.total(), nên không được hạch toán khi hóa đơn còn dòng chưa ghép đủ
        invoiceApi.assertFullyMatched(current.invoiceId());

        // 1. Chuyển RESERVED -> ALLOCATED (kích hoạt PoStatusUpdater cập nhật purchase_order.status)
        capacityAllocationService.commitAllocation(current.id());
        // Flush PoStatusUpdater trước khi clear cache để markPosted đọc match_line = ALLOCATED mới nhất
        entityManager.flush();
        entityManager.clear();

        // 2. Đồng bộ Match & Invoice -> POSTED (ghi invoice.posted_at và đúng 1 audit POST_MATCH)
        MatchProposal postedMatch = matchLifecycleApi.markPosted(current.id(), command.posterId());

        // 3. Sinh JournalEntry với payment_instruction_id = null
        LocalDate postingDate = command.postingDate() != null ? command.postingDate() : LocalDate.now();
        String entryNumber = generateEntryNumber(postingDate, current.id());
        JournalEntry entry = journalEntryMapper.toNewEntity(
                entryNumber,
                postedMatch,
                invoice,
                postingDate,
                invoice.total(),
                invoice.vatAmount(),
                command.posterId(),
                command.description()
        );
        JournalEntry saved = journalEntryRepository.saveAndFlush(entry);

        return new PostedBundle(saved, postedMatch);
    }

    @Override
    @Transactional(readOnly = true)
    public void assertPostingSegregationOfDuties(UUID matchId, UUID posterId) {
        if (posterId == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Thiếu thông tin người hạch toán (posterId)");
        }
        MatchProposal match = matchLifecycleApi.getMatch(matchId);
        soDGuard.checkPost(match, new ActorPrincipal(posterId, null, Set.of()));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<PostingResult> findByMatchId(UUID matchId) {
        if (matchId == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "matchId không được để trống");
        }
        return journalEntryRepository.findByMatchId(matchId)
                .map(journalEntryMapper::toPostingResult);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<PostingResult> findByInvoiceId(UUID invoiceId) {
        if (invoiceId == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "invoiceId không được để trống");
        }
        return journalEntryRepository.findByInvoiceId(invoiceId)
                .map(journalEntryMapper::toPostingResult);
    }

    private static String generateEntryNumber(LocalDate postingDate, UUID matchId) {
        String ym = YearMonth.from(postingDate).format(YM_FMT);
        String suffix = matchId.toString().replace("-", "").substring(0, 8).toUpperCase();
        return "JE-" + ym + "-" + suffix;
    }

    private record PostedBundle(JournalEntry entry, MatchProposal postedMatch) {}
}