-- =============================================================================
-- V9: documentos (CPF/CNPJ) criptografados na aplicação (AES-256-GCM).
-- Aditiva sobre V7/V8; não altera migrations anteriores.
--
-- * As colunas passam a guardar "enc:<versao>:<base64>". A chave nunca chega
--   ao banco: o SQL não consegue criptografar, então valores antigos em texto
--   (se existirem) são convertidos pela aplicação: DocumentEncryptionMaintenance,
--   executado na inicialização com DOCUMENT_ENCRYPTION_MIGRATE_ON_STARTUP=true.
--   A mesma rotina recriptografa valores de chaves antigas (rotação).
-- * Os CHECKs são NOT VALID: valem para toda escrita nova, sem bloquear a
--   migração caso exista algum valor antigo em texto. Depois da conversão,
--   podem ser validados com ALTER TABLE ... VALIDATE CONSTRAINT.
-- =============================================================================

ALTER TABLE public.establishment_infinitepay_configs DROP CONSTRAINT ck_infinitepay_config_doc_number;
ALTER TABLE public.establishment_infinitepay_configs
    ALTER COLUMN doc_number TYPE character varying(255);
ALTER TABLE public.establishment_infinitepay_configs
    ADD CONSTRAINT ck_infinitepay_config_doc_encrypted CHECK (doc_number LIKE 'enc:%') NOT VALID;

ALTER TABLE public.order_payments
    ALTER COLUMN sent_doc_number TYPE character varying(255),
    ALTER COLUMN merchant_document TYPE character varying(255);
ALTER TABLE public.order_payments
    ADD CONSTRAINT ck_order_payments_sent_doc_encrypted
        CHECK (sent_doc_number IS NULL OR sent_doc_number LIKE 'enc:%') NOT VALID,
    ADD CONSTRAINT ck_order_payments_merchant_document_encrypted
        CHECK (merchant_document IS NULL OR merchant_document LIKE 'enc:%') NOT VALID;
