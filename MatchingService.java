package com.skillexchange.service;

import com.skillexchange.dto.MatchResponse;
import com.skillexchange.dto.UserSkillResponse;
import com.skillexchange.entity.*;
import com.skillexchange.repository.UserRepository;
import com.skillexchange.repository.UserSkillRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import java.util.stream.Collectors;

@Service
@Transactional(readOnly = true)
public class MatchingService {

    private final UserRepository userRepository;
    private final UserSkillRepository userSkillRepository;

    public MatchingService(UserRepository userRepository, UserSkillRepository userSkillRepository) {
        this.userRepository = userRepository;
        this.userSkillRepository = userSkillRepository;
    }

    public List<MatchResponse> getRecommendedMatches(Long currentUserId) {
        return computeMatches(currentUserId, null, null, false);
    }

    public List<MatchResponse> searchMatches(Long currentUserId, String query, String categoryStr) {
        SkillCategory category = parseCategoryNullable(categoryStr);
        String q = (query == null || query.isBlank()) ? null : query.trim().toLowerCase();
        // When user searches explicitly, include other community users matching query/category even if score is 0
        return computeMatches(currentUserId, q, category, q != null || category != null);
    }

    private List<MatchResponse> computeMatches(Long currentUserId,
                                               String query,
                                               SkillCategory category,
                                               boolean includeNonMatchingOnSearch) {
        List<UserSkill> mySkills = userSkillRepository.findByUserIdWithDetails(currentUserId);
        Set<Long> myOfferedIds = mySkills.stream()
                .filter(us -> us.getType() == SkillType.OFFERED)
                .map(us -> us.getSkill().getId())
                .collect(Collectors.toSet());
        Set<Long> myWantedIds = mySkills.stream()
                .filter(us -> us.getType() == SkillType.WANTED)
                .map(us -> us.getSkill().getId())
                .collect(Collectors.toSet());

        List<User> candidates = userRepository.findAllExcept(currentUserId);
        Map<Long, List<UserSkill>> otherSkillsByUser = userSkillRepository.findAllExcludingUser(currentUserId)
                .stream()
                .collect(Collectors.groupingBy(us -> us.getUser().getId()));

        List<MatchResponse> results = new ArrayList<>();

        for (User candidate : candidates) {
            List<UserSkill> candidateSkills = otherSkillsByUser.getOrDefault(candidate.getId(), List.of());

            List<UserSkill> candidateOffered = candidateSkills.stream()
                    .filter(us -> us.getType() == SkillType.OFFERED)
                    .toList();
            List<UserSkill> candidateWanted = candidateSkills.stream()
                    .filter(us -> us.getType() == SkillType.WANTED)
                    .toList();

            // Apply search / category filters
            if (query != null || category != null) {
                boolean matchesFilter = matchesUserOrSkill(candidate, candidateSkills, query, category);
                if (!matchesFilter) {
                    continue;
                }
            }

            List<MatchResponse.SkillBrief> theyCanTeachMe = candidateOffered.stream()
                    .filter(us -> myWantedIds.contains(us.getSkill().getId()))
                    .map(us -> new MatchResponse.SkillBrief(
                            us.getSkill().getId(),
                            us.getSkill().getName(),
                            us.getSkill().getCategory().name(),
                            us.getSkill().getCategory().getDisplayName()))
                    .toList();

            List<MatchResponse.SkillBrief> iCanTeachThem = candidateWanted.stream()
                    .filter(us -> myOfferedIds.contains(us.getSkill().getId()))
                    .map(us -> new MatchResponse.SkillBrief(
                            us.getSkill().getId(),
                            us.getSkill().getName(),
                            us.getSkill().getCategory().name(),
                            us.getSkill().getCategory().getDisplayName()))
                    .toList();

            boolean mutual = !theyCanTeachMe.isEmpty() && !iCanTeachThem.isEmpty();
            int score = 0;
            if (mutual) {
                int pairs = Math.min(theyCanTeachMe.size(), iCanTeachThem.size());
                int extra = theyCanTeachMe.size() + iCanTeachThem.size() - (pairs * 2);
                score = Math.min(100, 70 + (pairs * 12) + (extra * 6));
            } else if (!theyCanTeachMe.isEmpty() || !iCanTeachThem.isEmpty()) {
                int count = theyCanTeachMe.size() + iCanTeachThem.size();
                score = Math.min(68, 35 + (count * 12));
            }

            if (score == 0 && !includeNonMatchingOnSearch) {
                continue;
            }

            String explanation = buildExplanation(candidate.getFullName(), theyCanTeachMe, iCanTeachThem, mutual);

            List<UserSkillResponse> offeredResponses = candidateOffered.stream()
                    .map(SkillService::toUserSkillResponse).toList();
            List<UserSkillResponse> wantedResponses = candidateWanted.stream()
                    .map(SkillService::toUserSkillResponse).toList();

            results.add(new MatchResponse(
                    candidate.getId(),
                    candidate.getFullName(),
                    candidate.getBio(),
                    candidate.getLocation(),
                    candidate.getAvatarUrl(),
                    offeredResponses,
                    wantedResponses,
                    theyCanTeachMe,
                    iCanTeachThem,
                    score,
                    mutual,
                    explanation
            ));
        }

        results.sort(Comparator
                .comparing(MatchResponse::mutualMatch).reversed()
                .thenComparing(Comparator.comparingInt(MatchResponse::matchScore).reversed())
                .thenComparing(MatchResponse::fullName, String.CASE_INSENSITIVE_ORDER));

        return results;
    }

    private boolean matchesUserOrSkill(User candidate, List<UserSkill> skills, String query, SkillCategory category) {
        boolean categoryOk = (category == null) || skills.stream()
                .anyMatch(us -> us.getSkill().getCategory() == category);
        if (!categoryOk) {
            return false;
        }
        if (query == null) {
            return true;
        }
        if (candidate.getFullName().toLowerCase().contains(query)) return true;
        if (candidate.getLocation() != null && candidate.getLocation().toLowerCase().contains(query)) return true;
        if (candidate.getBio() != null && candidate.getBio().toLowerCase().contains(query)) return true;
        return skills.stream().anyMatch(us ->
                us.getSkill().getName().toLowerCase().contains(query) ||
                us.getSkill().getCategory().getDisplayName().toLowerCase().contains(query)
        );
    }

    private String buildExplanation(String name,
                                    List<MatchResponse.SkillBrief> theyTeachMe,
                                    List<MatchResponse.SkillBrief> iTeachThem,
                                    boolean mutual) {
        String firstName = name.split("\\s+")[0];
        if (mutual) {
            String learn = theyTeachMe.stream().map(MatchResponse.SkillBrief::skillName).collect(Collectors.joining(", "));
            String teach = iTeachThem.stream().map(MatchResponse.SkillBrief::skillName).collect(Collectors.joining(", "));
            return "Mutual match! " + firstName + " can teach you " + learn + " and wants to learn " + teach + " from you.";
        }
        if (!theyTeachMe.isEmpty()) {
            String learn = theyTeachMe.stream().map(MatchResponse.SkillBrief::skillName).collect(Collectors.joining(", "));
            return firstName + " can teach you " + learn + ", which is on your learning wishlist.";
        }
        if (!iTeachThem.isEmpty()) {
            String teach = iTeachThem.stream().map(MatchResponse.SkillBrief::skillName).collect(Collectors.joining(", "));
            return "You can teach " + firstName + " " + teach + ", which they are looking to learn.";
        }
        return "Community member matching your search filters. Explore their skills to propose a custom swap.";
    }

    private SkillCategory parseCategoryNullable(String value) {
        if (value == null || value.isBlank() || value.equalsIgnoreCase("ALL")) {
            return null;
        }
        return SkillCategory.fromString(value);
    }
}
