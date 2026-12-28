-- V2: our first real change to the database.
--
-- Every time we load an order, the database looks up its items by order_id.
-- Without an index it reads the WHOLE order_items table to find them, which
-- gets slow as the shop grows. An index works like the index of a book:
-- it jumps straight to the right rows.
--
-- PostgreSQL does not create this index for a foreign key on its own.

CREATE INDEX idx_order_items_order_id ON order_items (order_id);
