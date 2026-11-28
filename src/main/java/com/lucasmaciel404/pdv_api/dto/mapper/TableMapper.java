package com.lucasmaciel404.pdv_api.dto.mapper;

import com.lucasmaciel404.pdv_api.dto.enums.model.TableStatusEnum;
import com.lucasmaciel404.pdv_api.dto.response.TableResponse;
import com.lucasmaciel404.pdv_api.model.OrderModel;
import com.lucasmaciel404.pdv_api.model.TableModel;
import org.springframework.stereotype.Component;

/**
 * A ocupação da mesa é derivada da comanda aberta, e não de um campo da
 * mesa: mesa e cartão ficam ocupados enquanto existir pedido OPEN.
 */
@Component
public class TableMapper {

    /**
     * @param openOrder comanda aberta da mesa, ou null se a mesa estiver livre
     */
    public TableResponse toResponse(TableModel table, OrderModel openOrder) {
        boolean occupied = openOrder != null;

        return new TableResponse(
                table.getId(),
                table.getNumber(),
                occupied ? TableStatusEnum.CLOSED : TableStatusEnum.OPEN,
                table.getCreatedAt(),
                table.getEstablishment().getId(),
                occupied && openOrder.getCard() != null
                        ? openOrder.getCard().getId()
                        : null,
                table.getActive(),
                occupied,
                occupied ? openOrder.getId() : null
        );
    }
}
