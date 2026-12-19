package com.skillexchange.service;

import com.skillexchange.dto.*;
import com.skillexchange.entity.*;
import com.skillexchange.exception.BadRequestException;
import com.skillexchange.exception.DuplicateResourceException;
import com.skillexchange.exception.ForbiddenException;
import com.skillexchange.exception.ResourceNotFoundException;
import com.skillexchange.repository.SkillRepository;
import com.skillexchange.repository.UserRepository;
import com.skillexchange.repository.UserSkillRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Arrays;
import java.util.List;

@Service
@Transactional(readOnly = true)
public class SkillService {

    private final SkillRepository skillRepository;
    private final UserSkillRepository userSkillRepository;
    private final UserRepository userRepository;

    public SkillService(SkillRepository skillRepository,
                        UserSkillRepository userSkillRepository,
                        UserRepository userRepository) {
        this.skillRepository = skillRepository;
        this.userSkillRepository = userSkillRepository;
        this.userRepository = userRepository;
    }

    public List<CategoryDTO> getCategories() {
        return Arrays.stream(SkillCategory.values())
                .map(c -> new CategoryDTO(c.name(), c.getDisplayName()))
                .toList();
    }

    public List<SkillResponse> listSkills(String query, String categoryStr) {
        SkillCategory category = parseCategoryNullable(categoryStr);
        String q = (query == null || query.isBlank()) ? null : query.trim();
        List<Skill> skills = skillRepository.searchSkills(q, category);
        return skills.stream().map(this::toSkillResponse).toList();
    }

    public SkillResponse getSkillById(Long id) {
        Skill skill = skillRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Skill not found."));
        return toSkillResponse(skill);
    }

    @Transactional
    public SkillResponse createCatalogSkill(SkillRequest request) {
        String name = request.name().trim();
        if (skillRepository.existsByNameIgnoreCase(name)) {
            throw new DuplicateResourceException("Skill '" + name + "' already exists in the catalog.");
        }
        SkillCategory category = SkillCategory.fromString(request.category());
        Skill skill = new Skill(name, category, trimToNull(request.description()));
        return toSkillResponse(skillRepository.save(skill));
    }

    @Transactional
    public SkillResponse updateCatalogSkill(Long id, SkillRequest request) {
        Skill skill = skillRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Skill not found."));

        String newName = request.name().trim();
        if (!skill.getName().equalsIgnoreCase(newName) && skillRepository.existsByNameIgnoreCase(newName)) {
            throw new DuplicateResourceException("Another skill named '" + newName + "' already exists.");
        }
        skill.setName(newName);
        skill.setCategory(SkillCategory.fromString(request.category()));
        skill.setDescription(trimToNull(request.description()));
        return toSkillResponse(skillRepository.save(skill));
    }

    public List<UserSkillResponse> browseUserSkills(String query, String categoryStr, String typeStr) {
        SkillCategory category = parseCategoryNullable(categoryStr);
        SkillType type = parseSkillTypeNullable(typeStr);
        String q = (query == null || query.isBlank()) ? null : query.trim();
        return userSkillRepository.browseUserSkills(q, category, type)
                .stream()
                .map(SkillService::toUserSkillResponse)
                .toList();
    }

    public List<UserSkillResponse> getMySkills(Long userId, String typeStr) {
        if (typeStr != null && !typeStr.isBlank()) {
            SkillType type = parseSkillTypeRequired(typeStr);
            return userSkillRepository.findByUserIdAndType(userId, type)
                    .stream().map(SkillService::toUserSkillResponse).toList();
        }
        return userSkillRepository.findByUserIdWithDetails(userId)
                .stream().map(SkillService::toUserSkillResponse).toList();
    }

    @Transactional
    public UserSkillResponse addUserSkill(Long userId, UserSkillRequest request) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found."));

        SkillType type = parseSkillTypeRequired(request.type());
        ProficiencyLevel proficiency = parseProficiency(request.proficiency());

        Skill skill;
        if (request.skillId() != null) {
            skill = skillRepository.findById(request.skillId())
                    .orElseThrow(() -> new ResourceNotFoundException("Selected skill was not found."));
        } else if (request.skillName() != null && !request.skillName().isBlank()) {
            String cleanName = request.skillName().trim();
            skill = skillRepository.findByNameIgnoreCase(cleanName)
                    .orElseGet(() -> {
                        SkillCategory cat = parseCategoryNullable(request.category());
                        return skillRepository.save(new Skill(
                                cleanName,
                                cat != null ? cat : SkillCategory.OTHER,
                                trimToNull(request.description())
                        ));
                    });
        } else {
            throw new BadRequestException("Please select an existing skill or enter a new skill name.");
        }

        if (userSkillRepository.existsByUserIdAndSkillIdAndType(userId, skill.getId(), type)) {
            throw new DuplicateResourceException("You have already listed '" + skill.getName()
                    + "' as a " + (type == SkillType.OFFERED ? "skill you teach" : "skill you want to learn") + ".");
        }

        UserSkill userSkill = new UserSkill(user, skill, type, proficiency, trimToNull(request.notes()));
        return toUserSkillResponse(userSkillRepository.save(userSkill));
    }

    @Transactional
    public UserSkillResponse updateUserSkill(Long userId, Long userSkillId, UserSkillUpdateRequest request) {
        UserSkill userSkill = userSkillRepository.findById(userSkillId)
                .orElseThrow(() -> new ResourceNotFoundException("User skill entry not found."));

        if (!userSkill.getUser().getId().equals(userId)) {
            throw new ForbiddenException("You can only edit your own skills.");
        }

        if (request.type() != null && !request.type().isBlank()) {
            SkillType newType = parseSkillTypeRequired(request.type());
            if (newType != userSkill.getType()
                    && userSkillRepository.existsByUserIdAndSkillIdAndType(userId, userSkill.getSkill().getId(), newType)) {
                throw new DuplicateResourceException("You already have this skill listed as " + newType.name() + ".");
            }
            userSkill.setType(newType);
        }

        if (request.proficiency() != null && !request.proficiency().isBlank()) {
            userSkill.setProficiency(parseProficiency(request.proficiency()));
        }

        if (request.notes() != null) {
            userSkill.setNotes(trimToNull(request.notes()));
        }

        if (request.category() != null && !request.category().isBlank()) {
            userSkill.getSkill().setCategory(SkillCategory.fromString(request.category()));
        }
        if (request.description() != null && !request.description().isBlank()) {
            userSkill.getSkill().setDescription(trimToNull(request.description()));
        }

        return toUserSkillResponse(userSkillRepository.save(userSkill));
    }

    @Transactional
    public void deleteUserSkill(Long userId, Long userSkillId) {
        UserSkill userSkill = userSkillRepository.findById(userSkillId)
                .orElseThrow(() -> new ResourceNotFoundException("User skill entry not found."));
        if (!userSkill.getUser().getId().equals(userId)) {
            throw new ForbiddenException("You can only delete your own skills.");
        }
        userSkillRepository.delete(userSkill);
    }

    private SkillResponse toSkillResponse(Skill skill) {
        return new SkillResponse(
                skill.getId(),
                skill.getName(),
                skill.getCategory().name(),
                skill.getCategory().getDisplayName(),
                skill.getDescription(),
                userSkillRepository.countBySkillIdAndType(skill.getId(), SkillType.OFFERED),
                userSkillRepository.countBySkillIdAndType(skill.getId(), SkillType.WANTED),
                skill.getCreatedAt()
        );
    }

    public static UserSkillResponse toUserSkillResponse(UserSkill us) {
        Skill s = us.getSkill();
        User u = us.getUser();
        return new UserSkillResponse(
                us.getId(),
                u.getId(),
                u.getFullName(),
                u.getLocation(),
                u.getAvatarUrl(),
                s.getId(),
                s.getName(),
                s.getCategory().name(),
                s.getCategory().getDisplayName(),
                s.getDescription(),
                us.getType().name(),
                us.getProficiency().name(),
                us.getNotes(),
                us.getCreatedAt()
        );
    }

    private SkillCategory parseCategoryNullable(String value) {
        if (value == null || value.isBlank() || value.equalsIgnoreCase("ALL")) {
            return null;
        }
        return SkillCategory.fromString(value);
    }

    private SkillType parseSkillTypeRequired(String value) {
        if (value == null || value.isBlank()) {
            throw new BadRequestException("Skill type is required (OFFERED or WANTED).");
        }
        try {
            return SkillType.valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new BadRequestException("Skill type must be OFFERED or WANTED.");
        }
    }

    private SkillType parseSkillTypeNullable(String value) {
        if (value == null || value.isBlank() || value.equalsIgnoreCase("ALL")) {
            return null;
        }
        return parseSkillTypeRequired(value);
    }

    private ProficiencyLevel parseProficiency(String value) {
        if (value == null || value.isBlank()) {
            return ProficiencyLevel.INTERMEDIATE;
        }
        try {
            return ProficiencyLevel.valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new BadRequestException("Proficiency must be BEGINNER, INTERMEDIATE, ADVANCED, or EXPERT.");
        }
    }

    private String trimToNull(String value) {
        if (value == null) return null;
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
