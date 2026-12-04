output "alb_dns_name" {
  value = aws_lb.main.dns_name
}

output "ecr_repository_url" {
  value = aws_ecr_repository.app.repository_url
}

output "secret_arn" {
  description = "Contains generated passwords; read with: aws secretsmanager get-secret-value --secret-id <arn>"
  value       = aws_secretsmanager_secret.app.arn
}

output "dlq_urls" {
  value = { for k, q in aws_sqs_queue.dlq : k => q.url }
}
