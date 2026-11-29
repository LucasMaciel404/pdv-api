-- =============================================================================
-- V14: instante da última troca de senha do usuário.
--
-- * Só acrescenta uma coluna anulável em users. Nenhum dado existente muda.
-- * Uso: o JWT é stateless (subject = e-mail, sem lista de revogação). Para
--   que a troca de senha encerre as sessões antigas, o filtro JWT recusa
--   tokens emitidos (claim iat, em segundos) antes deste instante.
-- * NULL = senha nunca trocada por estas rotas: todos os tokens válidos
--   continuam funcionando, como antes desta versão.
-- =============================================================================

ALTER TABLE public.users
    ADD COLUMN password_changed_at timestamp(6) with time zone;
