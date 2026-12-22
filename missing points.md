# Missing Points

these are the points i spot while reviewing code.

1. we are supposed to use SpringSessionBackedSessionRegistry not RedisSessionRepository. but i can't see the config in yaml like: 

`
spring:
  session:
    data:
      redis:
        repository-type: indexed
`

2. why did you decidede to not use csrf prevention in SecurityConfig ??
3. 