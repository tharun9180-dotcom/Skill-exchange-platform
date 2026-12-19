package com.skillexchange.service;

import com.skillexchange.dto.ActivityItemDTO;
import com.skillexchange.dto.DashboardResponse;
import com.skillexchange.dto.MatchResponse;
import com.skillexchange.entity.*;
import com.skillexchange.repository.ExchangeRequestRepository;
import com.skillexchange.repository.SkillRepository;
import com.skillexchange.repository.UserRepository;
import com.skillexchange.repository.UserSkillRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

@Service
@Transactional(readOnly = true)
public class DashboardService {

    private final UserRepository userRepository;
    private final UserSkillRepository userSkillRepository;
    private final ExchangeRequestRepository requestRepository;
    private final SkillRepository skillRepository;
    private final MatchingService matchingService;

    public DashboardService(UserRepository userRepository,
                            UserSkillRepository userSkillRepository,
                            ExchangeRequestRepository requestRepository,
                            SkillRepository skillRepository,
                            MatchingService matchingService) {
        this.userRepository = userRepository;
        this.userSkillRepository = userSkillRepository;
        this.requestRepository = requestRepository;
        this.skillRepository = skillRepository;
        this.matchingService = matchingService;
    }

    public DashboardResponse getDashboard(Long userId) {
        User user = userRepository.findById(userId).orElseThrow();
        long offered = userSkillRepository.countByUserIdAndType(userId, SkillType.OFFERED);
        long wanted = userSkillRepository.countByUserIdAndType(userId, SkillType.WANTED);
        long pendingIncoming = requestRepository.countByReceiverIdAndStatus(userId, ExchangeStatus.PENDING);
        long pendingOutgoing = requestRepository.countByRequesterIdAndStatus(userId, ExchangeStatus.PENDING);
        long accepted = requestRepository.countByUserAndStatus(userId, ExchangeStatus.ACCEPTED);
        long completed = requestRepository.countByUserAndStatus(userId, ExchangeStatus.COMPLETED);
        long totalSkills = skillRepository.count();

        List<MatchResponse> matches = matchingService.getRecommendedMatches(userId);
        List<MatchResponse> topMatches = matches.stream().limit(4).toList();

        List<ActivityItemDTO> activities = new ArrayList<>();

        for (ExchangeRequest er : requestRepository.findAllForUser(userId)) {
            boolean isOutgoing = er.getRequester().getId().equals(userId);
            String otherName = isOutgoing ? er.getReceiver().getFullName() : er.getRequester().getFullName();
            String title = isOutgoing
                    ? "Request to " + otherName
                    : "Request from " + otherName;
            String desc = "Offering " + er.getOfferedSkill().getName()
                    + " for " + er.getRequestedSkill().getName();
            activities.add(new ActivityItemDTO(
                    "EXCHANGE",
                    title,
                    desc,
                    er.getStatus().name(),
                    er.getUpdatedAt() != null ? er.getUpdatedAt() : er.getCreatedAt()
            ));
        }

        for (UserSkill us : userSkillRepository.findByUserIdWithDetails(userId)) {
            String action = us.getType() == SkillType.OFFERED ? "Added teaching skill" : "Added learning goal";
            activities.add(new ActivityItemDTO(
                    "SKILL",
                    action + ": " + us.getSkill().getName(),
                    us.getSkill().getCategory().getDisplayName() + " • " + us.getProficiency().name(),
                    us.getType().name(),
                    us.getCreatedAt()
            ));
        }

        activities.sort(Comparator.comparing(ActivityItemDTO::timestamp, Comparator.nullsLast(Comparator.reverseOrder())));
        List<ActivityItemDTO> recentActivity = activities.stream().limit(8).toList();

        return new DashboardResponse(
                user.getFullName(),
                offered,
                wanted,
                matches.size(),
                pendingIncoming,
                pendingOutgoing,
                accepted,
                completed,
                totalSkills,
                recentActivity,
                topMatches
        );
    }
}
