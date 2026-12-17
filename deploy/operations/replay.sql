-- 仅在 Auth 的受控操作员会话中按工单调用。重复操作、标识冲突和非法状态均返回 false。
SELECT eagle_replay_account_event(:'operation_id'::uuid, :'record_id', :'event_id', :'ticket') AS accepted;
