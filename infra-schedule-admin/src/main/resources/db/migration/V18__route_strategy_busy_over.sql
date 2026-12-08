-- 路由策略枚举重命名：BUSYOVER -> BUSY_OVER
UPDATE infra_schedule_job
SET route_strategy = 'BUSY_OVER'
WHERE route_strategy = 'BUSYOVER';
