package com.kakarote.ai_crm.entity.VO;

import java.time.LocalDateTime;

public record CustomerCloseCandidate(Long customerId, String companyName, String stage, Long ownerId,
                                     String poolStatus, LocalDateTime claimedAt) {}
