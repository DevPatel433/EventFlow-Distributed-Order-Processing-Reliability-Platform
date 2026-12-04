resource "random_password" "db" {
  length  = 32
  special = false
}

resource "random_password" "users" {
  for_each = toset(["alice", "bob", "admin"])
  length   = 24
  special  = false
}

resource "aws_secretsmanager_secret" "app" {
  name_prefix             = "${var.name}/app-"
  recovery_window_in_days = 7
}

resource "aws_secretsmanager_secret_version" "app" {
  secret_id = aws_secretsmanager_secret.app.id
  secret_string = jsonencode({
    db_password    = random_password.db.result
    alice_password = random_password.users["alice"].result
    bob_password   = random_password.users["bob"].result
    admin_password = random_password.users["admin"].result
  })
}

resource "aws_db_instance" "postgres" {
  identifier              = "${var.name}-db"
  engine                  = "postgres"
  engine_version          = "16"
  instance_class          = "db.t4g.micro"
  allocated_storage       = 20
  db_name                 = "eventflow"
  username                = "eventflow"
  password                = random_password.db.result
  vpc_security_group_ids  = [aws_security_group.data.id]
  storage_encrypted       = true
  backup_retention_period = 7
  skip_final_snapshot     = true # demo setting; set false for real data
  publicly_accessible     = false
}

resource "aws_elasticache_subnet_group" "redis" {
  name       = "${var.name}-redis"
  subnet_ids = data.aws_subnets.default.ids
}

resource "aws_elasticache_cluster" "redis" {
  cluster_id         = "${var.name}-redis"
  engine             = "redis"
  node_type          = "cache.t4g.micro"
  num_cache_nodes    = 1
  port               = 6379
  subnet_group_name  = aws_elasticache_subnet_group.redis.name
  security_group_ids = [aws_security_group.data.id]
}
