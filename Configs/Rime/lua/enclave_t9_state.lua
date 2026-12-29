-- 九宫格：把分段选过的词告诉键盘（写在 context 的属性里，键盘用 get_property 读）。
-- enclave_selected：每个选定的段一行「结束位置<Tab>文字」，位置是原始输入里的字节下标。
-- 键盘靠它知道拼音栏该从哪里接着选，选拼音重输后把选过的词再选回来。
local function selected(context)
  local lines = {}
  local composition = context.composition
  if composition:empty() then return "" end
  local segmentation = composition:toSegmentation()
  for i = 0, segmentation.size - 1 do
    local segment = segmentation:get_at(i)
    if segment.status == "kSelected" or segment.status == "kConfirmed" then
      local cand = segment:get_selected_candidate()
      if cand == nil then break end
      lines[#lines + 1] = tostring(segment._end) .. "\t" .. cand.text
    else
      break
    end
  end
  return table.concat(lines, "\n")
end

-- T132：两套方案共用。只在 Swift 已经从首屏找到表情词后查询最终菜单，
-- 不试选、不改输入。用同一个属性同步回复，旧方案、缺失或半段都不会返回 "="。
local function emoji_candidate(ctx, key)
  if key ~= "enclave_emoji_candidate" then return end
  local index = ctx:get_property(key):match("^%?(%d+)$")
  if not index then return end
  local seg = not ctx.composition:empty() and ctx.composition:back()
  local cand = seg and seg:get_candidate_at(tonumber(index))
  if cand and cand.start == 0 and cand._end == #ctx.input then
    -- 九宫格中各候选的读音不同，不能拿首选的拼写替代。
    ctx:set_property(key, "=" .. (cand.preedit or ""))
  else
    ctx:set_property(key, "-")
  end
end

return {
  init = function(env)
    local function update(ctx)
      local value = selected(ctx)
      if ctx:get_property("enclave_selected") ~= value then
        ctx:set_property("enclave_selected", value)
      end
    end
    local context = env.engine.context
    -- 打字、删除时发 update，选词只发 select。
    env.connections = {
      context.update_notifier:connect(update),
      context.select_notifier:connect(update),
      context.property_update_notifier:connect(emoji_candidate),
    }
  end,
  func = function(key, env)
    return 2 -- kNoop：不处理按键
  end,
  fini = function(env)
    for _, connection in ipairs(env.connections or {}) do connection:disconnect() end
  end,
}
