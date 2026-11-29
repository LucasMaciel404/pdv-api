package com.lucasmaciel404.pdv_api.service;

import com.lucasmaciel404.pdv_api.dto.enums.model.UserRoleEnum;
import com.lucasmaciel404.pdv_api.dto.response.ServiceFeeConfigResponse;
import com.lucasmaciel404.pdv_api.exception.ApiException;
import com.lucasmaciel404.pdv_api.model.Establishment;
import com.lucasmaciel404.pdv_api.model.UserEstablishment;
import com.lucasmaciel404.pdv_api.model.UserModel;
import com.lucasmaciel404.pdv_api.repository.EstablishmentRepository;
import com.lucasmaciel404.pdv_api.repository.OrderRepository;
import com.lucasmaciel404.pdv_api.repository.UserEstablishmentRepository;
import com.lucasmaciel404.pdv_api.security.AccessService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.UUID;

/**
 * Configuração da taxa de serviço do estabelecimento
 * ({@code establishments.default_service_fee_percentage}).
 *
 * <ul>
 *   <li>Consulta: OWNER e WAITER do estabelecimento.</li>
 *   <li>Alteração: somente OWNER, com assinatura operacional (como o
 *       cadastro comercial de produtos, mesas e cartões).</li>
 *   <li>A configuração vale para as comandas abertas depois dela: toda
 *       comanda guarda o próprio percentual na abertura (snapshot). Comandas
 *       abertas antes do snapshot existir são congeladas, no percentual que já
 *       usavam, na mesma transação da alteração. Comandas fechadas, pagamentos
 *       e histórico nunca são recalculados.</li>
 *   <li>Precisão: 0 a 100 com até 2 casas, sem arredondar a entrada; o valor
 *       da taxa continua calculado por {@code OrderTotals} (HALF_UP, 2 casas).</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
public class EstablishmentServiceFeeService {

    public static final String CODE_INVALID_SERVICE_FEE = "INVALID_SERVICE_FEE_PERCENTAGE";

    private static final BigDecimal HUNDRED = new BigDecimal("100");

    private final AccessService accessService;
    private final EstablishmentRepository establishmentRepository;
    private final UserEstablishmentRepository linkRepository;
    private final OrderRepository orderRepository;

    @Transactional(readOnly = true)
    public ServiceFeeConfigResponse get(UUID establishmentId, String email) {
        UserEstablishment link = accessService.requireMembership(email, establishmentId);

        if (link.getRole() != UserRoleEnum.OWNER && link.getRole() != UserRoleEnum.WAITER) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Você não tem permissão para consultar a taxa de serviço");
        }

        return toResponse(link.getEstablishment());
    }

    @Transactional
    public ServiceFeeConfigResponse update(UUID establishmentId, BigDecimal percentage, String email) {
        BigDecimal requested = validate(percentage);

        UserModel requester = accessService.requireAuthenticatedUser(email);

        // Quem não é OWNER recebe 403 sem travar o estabelecimento.
        if (!linkRepository.existsByUser_IdAndEstablishment_IdAndRole(
                requester.getId(), establishmentId, UserRoleEnum.OWNER)) {
            accessService.requireOwner(email, establishmentId);
        }

        // Serializa alterações simultâneas da configuração.
        Establishment establishment = establishmentRepository.lockById(establishmentId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN,
                        "Você não possui acesso a este estabelecimento"));

        accessService.requireOwner(email, establishmentId);
        accessService.requireOperational(establishmentId);

        BigDecimal current = normalize(establishment.getDefaultServiceFeePercentage());

        if (current.compareTo(requested) != 0) {
            // Antes de mudar: comandas abertas sem snapshot ficam com o
            // percentual que já estavam usando.
            orderRepository.freezeOpenOrdersServiceFee(establishmentId, current);

            establishment.setDefaultServiceFeePercentage(requested);
            establishmentRepository.save(establishment);
        }

        return toResponse(establishment);
    }

    /** 0 a 100, até 2 casas. Não arredonda: valor fora da precisão é recusado. */
    static BigDecimal validate(BigDecimal percentage) {
        if (percentage == null) {
            throw invalid("Informe o percentual da taxa de serviço.");
        }
        if (percentage.signum() < 0 || percentage.compareTo(HUNDRED) > 0) {
            throw invalid("O percentual deve estar entre 0 e 100.");
        }
        if (percentage.stripTrailingZeros().scale() > 2) {
            throw invalid("Use no máximo 2 casas decimais.");
        }
        return percentage.setScale(2, RoundingMode.UNNECESSARY);
    }

    private static BigDecimal normalize(BigDecimal value) {
        return (value == null ? BigDecimal.ZERO : value).setScale(2, RoundingMode.HALF_UP);
    }

    private static ApiException invalid(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, CODE_INVALID_SERVICE_FEE, message);
    }

    private static ServiceFeeConfigResponse toResponse(Establishment establishment) {
        return new ServiceFeeConfigResponse(
                establishment.getId(),
                normalize(establishment.getDefaultServiceFeePercentage())
        );
    }
}
