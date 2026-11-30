DECLARE

  PROCEDURE rename_consultee_group(
    p_old_name VARCHAR2
  , p_new_name VARCHAR2
  ) IS
    l_now TIMESTAMP := SYSTIMESTAMP;
  BEGIN

    FOR l_cgd IN (
      SELECT *
      FROM ${datasource.user}.consultee_group_details cgd
      WHERE cgd.name = p_old_name
      AND cgd.tip_flag = 1
    ) LOOP

      UPDATE ${datasource.user}.consultee_group_details
      SET tip_flag = NULL
        , end_timestamp = l_now
      WHERE id = l_cgd.id;

      INSERT INTO ${datasource.user}.consultee_group_details (
        cg_id
      , name
      , abbreviation
      , tip_flag
      , version_no
      , start_timestamp
      , display_order
      , csv_response_option_group_list
      , response_document_type
      ) VALUES (
        l_cgd.cg_id
      , p_new_name
      , l_cgd.abbreviation
      , 1
      , l_cgd.version_no + 1
      , l_now
      , l_cgd.display_order
      , l_cgd.csv_response_option_group_list
      , l_cgd.response_document_type
      );

      -- Team name is a separate copy, not synced from the group
      UPDATE ${datasource.user}.teams
      SET name = p_new_name
      WHERE type = 'CONSULTEE'
      AND scope_type = 'CONSULTEE'
      AND scope_id = TO_CHAR(l_cgd.cg_id);

    END LOOP;

  END rename_consultee_group;

BEGIN

  rename_consultee_group(p_old_name => 'OGA Technical Team', p_new_name => 'NSTA Technical Team');
  rename_consultee_group(p_old_name => 'OGA/NSTA Decommissioning Team', p_new_name => 'NSTA Asset Transition Management Team');

END;
/
