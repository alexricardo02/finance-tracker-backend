-- numeric(24,4) accepts NaN, which would then turn every total of that user into NaN, and rejects Infinity
-- with an error that does not say where it is. Both are reported here, before any column changes.
-- The lock keeps the running application from adding such a row between this check and the ALTERs.
LOCK TABLE incomes, expenses IN ACCESS EXCLUSIVE MODE;

DO $$
DECLARE
    target   record;
    affected bigint;
    problems text[] := '{}';
BEGIN
    FOR target IN
        SELECT * FROM (VALUES
            ('incomes', 'amount'), ('incomes', 'amount_primary_currency'),
            ('expenses', 'amount'), ('expenses', 'amount_primary_currency')
        ) AS t(table_name, column_name)
    LOOP
        EXECUTE format('SELECT count(*) FROM %I WHERE %I IN (''NaN'', ''Infinity'', ''-Infinity'')',
                       target.table_name, target.column_name) INTO affected;
        IF affected > 0 THEN
            problems := problems || format('%s.%s: %s row(s)', target.table_name, target.column_name, affected);
        END IF;
    END LOOP;

    IF cardinality(problems) > 0 THEN
        RAISE EXCEPTION 'V4 stopped before changing anything. NaN or Infinity found in %',
            array_to_string(problems, ', ');
    END IF;
END $$;

-- The cast goes through text because float8 -> numeric keeps only 15 significant digits,
-- which would alter large amounts such as 123456789012.3456.
ALTER TABLE incomes
    ALTER COLUMN amount TYPE numeric(24,4) USING round(amount::text::numeric, 4),
    ALTER COLUMN amount_primary_currency TYPE numeric(24,4) USING round(amount_primary_currency::text::numeric, 4);

ALTER TABLE expenses
    ALTER COLUMN amount TYPE numeric(24,4) USING round(amount::text::numeric, 4),
    ALTER COLUMN amount_primary_currency TYPE numeric(24,4) USING round(amount_primary_currency::text::numeric, 4);
