package com.lucasmaciel404.pdv_api.dto.mapper;

import com.lucasmaciel404.pdv_api.dto.response.UserResponse;
import com.lucasmaciel404.pdv_api.model.UserModel;
import org.springframework.stereotype.Component;

@Component
public class UserMapper {

    /**
     * @param subscriptionActive campo legado mantido por compatibilidade com o
     *                           Mobile, calculado a partir das assinaturas dos
     *                           estabelecimentos (não da coluna antiga).
     *                           subscriptionId e subscriptionDate seguem as
     *                           colunas antigas e são apenas informativos.
     */
    public UserResponse toResponse(UserModel user, boolean subscriptionActive) {
        return new UserResponse(
                user.getId(),
                user.getName(),
                user.getEmail(),
                user.getRole(),
                user.getStripeCustomerId(),
                user.getSubscriptionId(),
                subscriptionActive,
                user.getSubscriptionDate()
        );
    }
}