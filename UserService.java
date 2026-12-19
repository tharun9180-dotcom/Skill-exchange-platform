package com.skillexchange.service;

import com.skillexchange.dto.*;
import com.skillexchange.entity.SkillType;
import com.skillexchange.entity.User;
import com.skillexchange.entity.UserSkill;
import com.skillexchange.exception.BadRequestException;
import com.skillexchange.exception.DuplicateResourceException;
import com.skillexchange.exception.ResourceNotFoundException;
import com.skillexchange.exception.UnauthorizedException;
import com.skillexchange.repository.UserRepository;
import com.skillexchange.repository.UserSkillRepository;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@Transactional(readOnly = true)
public class UserService {

    private final UserRepository userRepository;
    private final UserSkillRepository userSkillRepository;
    private final PasswordEncoder passwordEncoder;

    public UserService(UserRepository userRepository,
                       UserSkillRepository userSkillRepository,
                       PasswordEncoder passwordEncoder) {
        this.userRepository = userRepository;
        this.userSkillRepository = userSkillRepository;
        this.passwordEncoder = passwordEncoder;
    }

    @Transactional
    public UserResponse registerUser(RegisterRequest request) {
        String email = request.email().trim().toLowerCase();
        if (userRepository.existsByEmailIgnoreCase(email)) {
            throw new DuplicateResourceException("An account with email '" + email + "' is already registered.");
        }

        User user = new User();
        user.setFullName(request.fullName().trim());
        user.setEmail(email);
        user.setPassword(passwordEncoder.encode(request.password()));
        user.setBio(trimToNull(request.bio()));
        user.setLocation(trimToNull(request.location()));
        user.setAvatarUrl(sanitizeUrl(request.avatarUrl()));
        user.setRole("ROLE_USER");

        User saved = userRepository.save(user);
        return toUserResponse(saved, List.of());
    }

    public User getCurrentUserEntity(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()
                || "anonymousUser".equals(authentication.getName())) {
            throw new UnauthorizedException("Please sign in to access this resource.");
        }
        return userRepository.findByEmailIgnoreCase(authentication.getName())
                .orElseThrow(() -> new UnauthorizedException("Authenticated user account not found."));
    }

    public UserResponse getProfile(Long userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found."));
        List<UserSkill> userSkills = userSkillRepository.findByUserIdWithDetails(userId);
        return toUserResponse(user, userSkills);
    }

    public UserResponse getPublicProfile(Long userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found."));
        List<UserSkill> userSkills = userSkillRepository.findByUserIdWithDetails(userId);
        List<UserSkillResponse> offered = userSkills.stream()
                .filter(us -> us.getType() == SkillType.OFFERED)
                .map(SkillService::toUserSkillResponse)
                .toList();
        List<UserSkillResponse> wanted = userSkills.stream()
                .filter(us -> us.getType() == SkillType.WANTED)
                .map(SkillService::toUserSkillResponse)
                .toList();
        return new UserResponse(
                user.getId(),
                user.getFullName(),
                null, // hide private email on public profiles
                user.getBio(),
                user.getLocation(),
                user.getAvatarUrl(),
                user.getCreatedAt(),
                offered,
                wanted
        );
    }

    @Transactional
    public UserResponse updateProfile(Long userId, UpdateProfileRequest request) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found."));

        if (request.fullName() != null && !request.fullName().isBlank()) {
            user.setFullName(request.fullName().trim());
        }
        if (request.bio() != null) {
            user.setBio(trimToNull(request.bio()));
        }
        if (request.location() != null) {
            user.setLocation(trimToNull(request.location()));
        }
        if (request.avatarUrl() != null) {
            user.setAvatarUrl(sanitizeUrl(request.avatarUrl()));
        }

        User updated = userRepository.save(user);
        List<UserSkill> userSkills = userSkillRepository.findByUserIdWithDetails(userId);
        return toUserResponse(updated, userSkills);
    }

    public List<UserSummaryResponse> listCommunityUsers(String query, Long excludeUserId) {
        List<User> users = (query != null && !query.isBlank())
                ? userRepository.searchUsers(query.trim())
                : userRepository.findAll();

        return users.stream()
                .filter(u -> excludeUserId == null || !u.getId().equals(excludeUserId))
                .map(u -> new UserSummaryResponse(
                        u.getId(), u.getFullName(), u.getBio(),
                        u.getLocation(), u.getAvatarUrl(), u.getCreatedAt()
                ))
                .toList();
    }

    public UserResponse toUserResponse(User user, List<UserSkill> userSkills) {
        List<UserSkillResponse> offered = userSkills.stream()
                .filter(us -> us.getType() == SkillType.OFFERED)
                .map(SkillService::toUserSkillResponse)
                .toList();
        List<UserSkillResponse> wanted = userSkills.stream()
                .filter(us -> us.getType() == SkillType.WANTED)
                .map(SkillService::toUserSkillResponse)
                .toList();

        return new UserResponse(
                user.getId(),
                user.getFullName(),
                user.getEmail(),
                user.getBio(),
                user.getLocation(),
                user.getAvatarUrl(),
                user.getCreatedAt(),
                offered,
                wanted
        );
    }

    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private String sanitizeUrl(String url) {
        String trimmed = trimToNull(url);
        if (trimmed == null) {
            return null;
        }
        String lower = trimmed.toLowerCase();
        if (lower.startsWith("http://") || lower.startsWith("https://") || lower.startsWith("/")) {
            return trimmed;
        }
        throw new BadRequestException("Avatar URL must start with http://, https://, or /.");
    }
}
