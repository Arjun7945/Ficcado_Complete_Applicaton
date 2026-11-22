-- V7__invoice_sequence.sql
-- Check C11: Dedicated database sequence for monotonic, collision-free invoice numbers
-- across concurrent JVM instances and distributed worker nodes.

CREATE SEQUENCE IF NOT EXISTS invoice_number_seq START WITH 1 INCREMENT BY 1;
