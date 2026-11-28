package com.lucasmaciel404.pdv_api.service;

import com.lucasmaciel404.pdv_api.dto.response.MeResponse;
import com.lucasmaciel404.pdv_api.model.Establishment;
import com.lucasmaciel404.pdv_api.model.UserModel;
import com.lucasmaciel404.pdv_api.repository.UserEstablishmentRepository;
import com.lucasmaciel404.pdv_api.security.AccessService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.List;

@Service
@RequiredArgsConstructor
public class MeService {

    private final AccessService accessService;
    private final UserEstablishmentRepository userEstablishmentRepository;

    @Transactional(readOnly = true)
    public MeResponse getMe(String email) {
        UserModel user = accessService.requireAuthenticatedUser(email);

        List<MeResponse.Membership> memberships = userEstablishmentRepository
                .findAllByUser_Id(user.getId())
                .stream()
                .map(link -> {
                    Establishment establishment = link.getEstablishment();
                    return new MeResponse.Membership(
                            establishment.getId(),
                            establishment.getName(),
                            establishment.getActive(),
                            link.getRole()
                    );
                })
                .sorted(Comparator.comparing(
                        MeResponse.Membership::establishmentName,
                        Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER)
                ))
                .toList();

        return new MeResponse(
                user.getId(),
                user.getName(),
                user.getEmail(),
                memberships
        );
    }
}
