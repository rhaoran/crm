-- Rename the built-in label while preserving stage codes and tenant-specific labels.
WITH stage_fields AS (
    SELECT field_id, tenant_id, NULLIF(btrim(options), '')::jsonb AS stages
    FROM crm_custom_field
    WHERE entity_type = 'customer' AND field_name = 'stage'
), stage_options AS (
    SELECT field_id, tenant_id, option_data, position,
           option_data->>'value' = 'qualified'
               AND option_data->>'label' IN ('资格审查', '资格审核', '已验证') AS should_rename
    FROM stage_fields
    CROSS JOIN LATERAL jsonb_array_elements(
        CASE WHEN jsonb_typeof(stages) = 'array' THEN stages ELSE '[]'::jsonb END
    ) WITH ORDINALITY AS entry(option_data, position)
), renamed AS (
    SELECT field_id, tenant_id,
           jsonb_agg(
               CASE WHEN should_rename THEN jsonb_set(option_data, '{label}', to_jsonb('建立连接'::text))
                    ELSE option_data END
               ORDER BY position
           )::text AS options
    FROM stage_options
    GROUP BY field_id, tenant_id
    HAVING bool_or(should_rename)
)
UPDATE crm_custom_field AS field
SET options = renamed.options, update_time = CURRENT_TIMESTAMP
FROM renamed
WHERE field.field_id = renamed.field_id AND field.tenant_id = renamed.tenant_id;
