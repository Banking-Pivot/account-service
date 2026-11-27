-- Who can open each product is now decided by the catalog of Product Service, where the bank
-- can change it, so the database no longer repeats that rule. The account still records the
-- customer type and profile it was opened with, and its product still has to match its family.
ALTER TABLE accounts DROP CONSTRAINT ck_accounts_product_customer;
