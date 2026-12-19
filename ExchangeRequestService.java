package com.skillexchange.service;

import com.skillexchange.dto.ExchangeRequestCreateDTO;
import com.skillexchange.dto.ExchangeRequestResponse;
import com.skillexchange.entity.*;
import com.skillexchange.exception.BadRequestException;
import com.skillexchange.exception.DuplicateResourceException;
import com.skillexchange.exception.ForbiddenException;
import com.skillexchange.exception.ResourceNotFoundException;
import com.skillexchange.repository.ExchangeRequestRepository;
import com.skillexchange.repository.SkillRepository;
import com.skillexchange.repository.UserRepository;
import com.skillexchange.repository.UserSkillRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@Transactional(readOnly = true)
public class ExchangeRequestService {

    private final ExchangeRequestRepository requestRepository;
    private final UserRepository userRepository;
    private final SkillRepository skillRepository;
    private final UserSkillRepository userSkillRepository;

    public ExchangeRequestService(ExchangeRequestRepository requestRepository,
                                  UserRepository userRepository,
                                  SkillRepository skillRepository,
                                  UserSkillRepository userSkillRepository) {
        this.requestRepository = requestRepository;
        this.userRepository = userRepository;
        this.skillRepository = skillRepository;
        this.userSkillRepository = userSkillRepository;
    }

    @Transactional
    public ExchangeRequestResponse createRequest(Long requesterId, ExchangeRequestCreateDTO dto) {
        if (requesterId.equals(dto.receiverId())) {
            throw new BadRequestException("You cannot send an exchange request to yourself.");
        }

        User requester = userRepository.findById(requesterId)
                .orElseThrow(() -> new ResourceNotFoundException("Requester account not found."));
        User receiver = userRepository.findById(dto.receiverId())
                .orElseThrow(() -> new ResourceNotFoundException("Target user not found."));
        Skill offeredSkill = skillRepository.findById(dto.offeredSkillId())
                .orElseThrow(() -> new ResourceNotFoundException("Offered skill not found."));
        Skill requestedSkill = skillRepository.findById(dto.requestedSkillId())
                .orElseThrow(() -> new ResourceNotFoundException("Requested skill not found."));

        // Validate that requester actually offers the offered skill and receiver offers the requested skill
        boolean requesterOffers = userSkillRepository.existsByUserIdAndSkillIdAndType(
                requesterId, offeredSkill.getId(), SkillType.OFFERED);
        if (!requesterOffers) {
            throw new BadRequestException("Please add '" + offeredSkill.getName()
                    + "' to your 'Skills I Teach' list before offering it.");
        }

        boolean receiverOffers = userSkillRepository.existsByUserIdAndSkillIdAndType(
                receiver.getId(), requestedSkill.getId(), SkillType.OFFERED);
        if (!receiverOffers) {
            throw new BadRequestException(receiver.getFullName() + " does not currently offer '"
                    + requestedSkill.getName() + "'.");
        }

        List<ExchangeStatus> activeStatuses = List.of(ExchangeStatus.PENDING, ExchangeStatus.ACCEPTED);
        boolean duplicate = requestRepository.existsActiveDuplicate(
                requesterId, receiver.getId(), offeredSkill.getId(), requestedSkill.getId(), activeStatuses);
        if (duplicate) {
            throw new DuplicateResourceException("An active exchange request for "
                    + offeredSkill.getName() + " ↔ " + requestedSkill.getName()
                    + " already exists with " + receiver.getFullName() + ".");
        }

        ExchangeRequest entity = new ExchangeRequest();
        entity.setRequester(requester);
        entity.setReceiver(receiver);
        entity.setOfferedSkill(offeredSkill);
        entity.setRequestedSkill(requestedSkill);
        entity.setStatus(ExchangeStatus.PENDING);
        entity.setMessage(trimToNull(dto.message()));

        ExchangeRequest saved = requestRepository.save(entity);
        return toResponse(saved, requesterId);
    }

    public List<ExchangeRequestResponse> getIncoming(Long userId) {
        return requestRepository.findIncomingByUserId(userId)
                .stream().map(er -> toResponse(er, userId)).toList();
    }

    public List<ExchangeRequestResponse> getOutgoing(Long userId) {
        return requestRepository.findOutgoingByUserId(userId)
                .stream().map(er -> toResponse(er, userId)).toList();
    }

    public List<ExchangeRequestResponse> getAllForUser(Long userId) {
        return requestRepository.findAllForUser(userId)
                .stream().map(er -> toResponse(er, userId)).toList();
    }

    public List<ExchangeRequestResponse> getAcceptedAndCompleted(Long userId) {
        return requestRepository.findForUserByStatuses(
                        userId, List.of(ExchangeStatus.ACCEPTED, ExchangeStatus.COMPLETED))
                .stream().map(er -> toResponse(er, userId)).toList();
    }

    @Transactional
    public ExchangeRequestResponse acceptRequest(Long userId, Long requestId, String responseNote) {
        ExchangeRequest er = getRequestOrThrow(requestId);
        if (!er.getReceiver().getId().equals(userId)) {
            throw new ForbiddenException("Only the receiver can accept this exchange request.");
        }
        if (er.getStatus() != ExchangeStatus.PENDING) {
            throw new BadRequestException("Only pending requests can be accepted.");
        }
        er.setStatus(ExchangeStatus.ACCEPTED);
        if (responseNote != null && !responseNote.isBlank()) {
            er.setResponseNote(responseNote.trim());
        }
        return toResponse(requestRepository.save(er), userId);
    }

    @Transactional
    public ExchangeRequestResponse rejectRequest(Long userId, Long requestId, String responseNote) {
        ExchangeRequest er = getRequestOrThrow(requestId);
        if (!er.getReceiver().getId().equals(userId)) {
            throw new ForbiddenException("Only the receiver can reject this exchange request.");
        }
        if (er.getStatus() != ExchangeStatus.PENDING) {
            throw new BadRequestException("Only pending requests can be rejected.");
        }
        er.setStatus(ExchangeStatus.REJECTED);
        if (responseNote != null && !responseNote.isBlank()) {
            er.setResponseNote(responseNote.trim());
        }
        return toResponse(requestRepository.save(er), userId);
    }

    @Transactional
    public ExchangeRequestResponse cancelRequest(Long userId, Long requestId, String responseNote) {
        ExchangeRequest er = getRequestOrThrow(requestId);
        if (!er.getRequester().getId().equals(userId)) {
            throw new ForbiddenException("Only the sender can cancel this exchange request.");
        }
        if (er.getStatus() != ExchangeStatus.PENDING) {
            throw new BadRequestException("Only pending requests can be cancelled.");
        }
        er.setStatus(ExchangeStatus.CANCELLED);
        if (responseNote != null && !responseNote.isBlank()) {
            er.setResponseNote(responseNote.trim());
        }
        return toResponse(requestRepository.save(er), userId);
    }

    @Transactional
    public ExchangeRequestResponse completeExchange(Long userId, Long requestId, String responseNote) {
        ExchangeRequest er = getRequestOrThrow(requestId);
        boolean participant = er.getRequester().getId().equals(userId) || er.getReceiver().getId().equals(userId);
        if (!participant) {
            throw new ForbiddenException("Only exchange participants can mark this exchange as completed.");
        }
        if (er.getStatus() != ExchangeStatus.ACCEPTED) {
            throw new BadRequestException("Only accepted exchanges can be marked as completed.");
        }
        er.setStatus(ExchangeStatus.COMPLETED);
        if (responseNote != null && !responseNote.isBlank()) {
            er.setResponseNote(responseNote.trim());
        }
        return toResponse(requestRepository.save(er), userId);
    }

    private ExchangeRequest getRequestOrThrow(Long id) {
        return requestRepository.findByIdWithDetails(id)
                .orElseThrow(() -> new ResourceNotFoundException("Exchange request not found."));
    }

    private ExchangeRequestResponse toResponse(ExchangeRequest er, Long currentUserId) {
        String direction = er.getRequester().getId().equals(currentUserId) ? "OUTGOING" : "INCOMING";
        return new ExchangeRequestResponse(
                er.getId(),
                er.getRequester().getId(),
                er.getRequester().getFullName(),
                er.getRequester().getAvatarUrl(),
                er.getReceiver().getId(),
                er.getReceiver().getFullName(),
                er.getReceiver().getAvatarUrl(),
                er.getOfferedSkill().getId(),
                er.getOfferedSkill().getName(),
                er.getOfferedSkill().getCategory().getDisplayName(),
                er.getRequestedSkill().getId(),
                er.getRequestedSkill().getName(),
                er.getRequestedSkill().getCategory().getDisplayName(),
                er.getStatus().name(),
                er.getMessage(),
                er.getResponseNote(),
                direction,
                er.getCreatedAt(),
                er.getUpdatedAt()
        );
    }

    private String trimToNull(String value) {
        if (value == null) return null;
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
