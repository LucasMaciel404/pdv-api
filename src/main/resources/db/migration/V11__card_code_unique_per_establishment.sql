-- =============================================================================
-- V11: código do cartão único por estabelecimento (não mais no banco inteiro).
--
-- * Antes, card_code era único globalmente (restrição gerada pelo Hibernate na
--   V1): o mesmo cartão NFC não podia ser cadastrado em dois estabelecimentos.
-- * Agora a unicidade é (establishment_id, card_code). Toda busca por código já
--   é feita dentro do estabelecimento, então nenhuma consulta muda.
-- * Não altera dados: todo conjunto único globalmente também é único por
--   estabelecimento.
-- =============================================================================

ALTER TABLE public.cards DROP CONSTRAINT ukjsc7wesl9ynfil8esgd54xwo0;

ALTER TABLE public.cards
    ADD CONSTRAINT uk_cards_establishment_card_code UNIQUE (establishment_id, card_code);
