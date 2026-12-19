package com.skillexchange.service;

import com.skillexchange.dto.ContactRequest;
import com.skillexchange.entity.ContactMessage;
import com.skillexchange.repository.ContactMessageRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ContactService {

    private final ContactMessageRepository contactMessageRepository;

    public ContactService(ContactMessageRepository contactMessageRepository) {
        this.contactMessageRepository = contactMessageRepository;
    }

    @Transactional
    public ContactMessage submit(ContactRequest request) {
        ContactMessage message = new ContactMessage(
                request.name().trim(),
                request.email().trim().toLowerCase(),
                request.subject().trim(),
                request.message().trim()
        );
        return contactMessageRepository.save(message);
    }
}
